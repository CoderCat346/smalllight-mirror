package page.farba.smalllight.ui.home

import android.app.Application
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.DuplicateFinder
import page.farba.smalllight.core.DuplicateScan
import page.farba.smalllight.core.LibrarySnapshot
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.Plan
import page.farba.smalllight.core.Planner
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.VideoCodec
import page.farba.smalllight.data.CompressionSettings
import page.farba.smalllight.data.DiagnosticsRecorder
import page.farba.smalllight.data.JournalRepository
import page.farba.smalllight.data.MediaStoreScanner
import page.farba.smalllight.data.StorageAccess
import page.farba.smalllight.service.CompressionOptions
import page.farba.smalllight.service.CompressionRunManager
import page.farba.smalllight.service.CompressionService
import page.farba.smalllight.service.RunState

sealed interface HomeUiState {
    data object NeedsPermission : HomeUiState
    data object Scanning : HomeUiState
    data class Ready(val plan: Plan) : HomeUiState
    data class Failed(val message: String) : HomeUiState
}

/** Lazy exact-duplicate scan shown inside the plan confirmation (ADR 0015). */
sealed interface DuplicateUiState {
    data object Idle : DuplicateUiState
    data class Scanning(val checked: Int = 0, val total: Int = 0) : DuplicateUiState
    data class Ready(val scan: DuplicateScan) : DuplicateUiState
    data class Failed(val message: String) : DuplicateUiState
}

/**
 * Owns the read-only scan: permission state, MediaStore snapshot, the current
 * plan, and a content observer that re-plans quietly when the library changes.
 *
 * The plan is filtered through the journal's fast path so files already
 * handled under the current policy are not promised again (ADR 0003, 0011).
 * The run itself lives in [CompressionService]; this exposes its state and
 * control requests to Compose.
 */
class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val planner = Planner()
    private val scanner = MediaStoreScanner(application)
    private val journal = JournalRepository(application)

    private val _mode = MutableStateFlow(CompressionMode.SpaceSaver)
    val mode: StateFlow<CompressionMode> = _mode.asStateFlow()

    private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.NeedsPermission)
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    val runState: StateFlow<RunState> = CompressionRunManager.state

    private val _duplicateState = MutableStateFlow<DuplicateUiState>(DuplicateUiState.Idle)
    val duplicateState: StateFlow<DuplicateUiState> = _duplicateState.asStateFlow()

    private var candidates: List<MediaCandidate> = emptyList()
    private var snapshot: LibrarySnapshot? = null
    private var dirty = false
    private var activeCodec: VideoCodec? = null

    private var scanJob: Job? = null
    private var silentJob: Job? = null
    private var planJob: Job? = null
    private var duplicateJob: Job? = null

    /**
     * MediaStore notifies on the collection URI that changed, so all three are
     * observed. Registered for the lifetime of the view model.
     */
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            dirty = true
            if (_uiState.value is HomeUiState.Ready) scheduleSilentRescan()
        }
    }

    private val observedUris = listOf(
        MediaStore.Files.getContentUri("external"),
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
    )

    init {
        observedUris.forEach { uri ->
            try {
                application.contentResolver.registerContentObserver(uri, true, observer)
            } catch (_: Exception) {
                // Without read access the provider can refuse observers; the
                // explicit scan path still reports permission problems.
            }
        }

        // When a run finishes, rescan so the plan reflects the new sizes and
        // the journal marks the fresh WebP outputs as done.
        viewModelScope.launch {
            var wasFinished = false
            CompressionRunManager.state.collect { state ->
                val finished = state is RunState.Finished
                if (finished && !wasFinished) refresh()
                wasFinished = finished
            }
        }
    }

    /** Called when Home resumes, including when returning from the Settings screen. */
    fun onResume() {
        if (!StorageAccess.isGranted(getApplication())) {
            if (_uiState.value !is HomeUiState.NeedsPermission) {
                _uiState.value = HomeUiState.NeedsPermission
            }
            return
        }
        val codecChanged = activeCodec != currentVideoCodec()
        when (_uiState.value) {
            is HomeUiState.NeedsPermission, is HomeUiState.Failed -> refresh()
            is HomeUiState.Ready -> if (dirty || codecChanged) refresh()
            is HomeUiState.Scanning -> Unit
        }
    }

    /** Full, visible scan. */
    fun refresh() {
        silentJob?.cancel()
        scanJob?.cancel()
        clearDuplicateScan()
        scanJob = viewModelScope.launch {
            if (!StorageAccess.isGranted(getApplication())) {
                _uiState.value = HomeUiState.NeedsPermission
                return@launch
            }
            _uiState.value = HomeUiState.Scanning
            try {
                val result = scanner.scan()
                activeCodec = currentVideoCodec()
                val policy = policyFor(_mode.value)
                val plan = buildPlan(result.candidates, policy)
                candidates = result.candidates
                snapshot = result.snapshot
                dirty = false
                _uiState.value = HomeUiState.Ready(plan)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                _uiState.value = HomeUiState.NeedsPermission
            } catch (e: Exception) {
                _uiState.value = HomeUiState.Failed(
                    e.message ?: "Could not read the media library.",
                )
            }
        }
    }

    /** Re-plans cached candidates under the new mode without rescanning MediaStore. */
    fun setMode(newMode: CompressionMode) {
        if (newMode == _mode.value) return
        _mode.value = newMode
        if (_uiState.value !is HomeUiState.Ready) return
        val currentCandidates = candidates
        if (currentCandidates.isEmpty()) return
        planJob?.cancel()
        planJob = viewModelScope.launch {
            activeCodec = currentVideoCodec()
            val policy = policyFor(_mode.value)
            val plan = buildPlan(currentCandidates, policy)
            if (_uiState.value is HomeUiState.Ready) {
                _uiState.value = HomeUiState.Ready(plan)
            }
        }
    }

    /**
     * Lazily hashes same-size candidates for the opt-in duplicate checkbox.
     * Off by default; toggling off cancels the scan and clears its preview.
     */
    fun setDuplicateCheckEnabled(enabled: Boolean) {
        if (!enabled) {
            clearDuplicateScan()
            return
        }
        if (_duplicateState.value is DuplicateUiState.Scanning ||
            _duplicateState.value is DuplicateUiState.Ready
        ) {
            return
        }
        duplicateJob?.cancel()
        val snapshot = candidates.toList()
        duplicateJob = viewModelScope.launch {
            _duplicateState.value = DuplicateUiState.Scanning()
            try {
                val scan = withContext(Dispatchers.IO) {
                    DuplicateFinder().find(
                        candidates = snapshot,
                        isCancelled = { !isActive },
                        onProgress = { checked, total ->
                            _duplicateState.value = DuplicateUiState.Scanning(checked, total)
                        },
                    )
                }
                _duplicateState.value = if (scan.cancelled) {
                    DuplicateUiState.Idle
                } else {
                    DuplicateUiState.Ready(scan)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _duplicateState.value = DuplicateUiState.Failed(
                    e.message ?: "Could not check for duplicates",
                )
            }
        }
    }

    fun clearDuplicateScan() {
        duplicateJob?.cancel()
        duplicateJob = null
        _duplicateState.value = DuplicateUiState.Idle
    }

    fun startCompression(
        mode: CompressionMode,
        removeDuplicates: Boolean = false,
        writeDuplicateMap: Boolean = false,
    ) {
        val options = CompressionOptions(
            removeDuplicates = removeDuplicates,
            writeDuplicateMap = removeDuplicates && writeDuplicateMap,
            videoCodec = currentVideoCodec(),
        )
        if (!CompressionRunManager.markStarting(mode, options)) return
        clearDuplicateScan()
        try {
            CompressionService.start(getApplication(), mode, options)
        } catch (e: Exception) {
            CompressionRunManager.startFailed(e.message)
        }
    }

    fun pauseRun() {
        CompressionRunManager.requestPause()
    }

    fun resumeRun() {
        CompressionRunManager.requestResume()
    }

    fun cancelRun() {
        CompressionRunManager.requestCancel()
    }

    fun dismissSummary() {
        CompressionRunManager.dismissFinished()
    }

    private suspend fun buildPlan(candidates: List<MediaCandidate>, policy: Policy): Plan {
        val handled = journal.handledPaths(policy, candidates)
        val plan = withContext(Dispatchers.Default) {
            planner.plan(candidates, policy, handledPaths = handled)
        }
        DiagnosticsRecorder.recordPlan(plan, policy.mode)
        return plan
    }

    private fun scheduleSilentRescan() {
        silentJob?.cancel()
        silentJob = viewModelScope.launch {
            delay(SILENT_RESCAN_DELAY_MS)
            silentRescan()
        }
    }

    /**
     * A library change while Home is showing numbers. The snapshot diff decides
     * whether anything actually changed; if not, the UI is left alone.
     */
    private suspend fun silentRescan() {
        if (scanJob?.isActive == true) return
        val previous = snapshot ?: return
        if (!StorageAccess.isGranted(getApplication())) return
        try {
            val result = scanner.scan()
            val delta = result.snapshot.deltaFrom(previous)
            if (!delta.hasChanges) {
                dirty = false
                return
            }
            activeCodec = currentVideoCodec()
            val policy = policyFor(_mode.value)
            val plan = buildPlan(result.candidates, policy)
            candidates = result.candidates
            snapshot = result.snapshot
            dirty = false
            if (_uiState.value is HomeUiState.Ready) {
                _uiState.value = HomeUiState.Ready(plan)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            _uiState.value = HomeUiState.NeedsPermission
        } catch (_: Exception) {
            // A background refresh must never replace good numbers with an error.
        }
    }

    private fun currentVideoCodec(): VideoCodec =
        CompressionSettings.videoCodec(getApplication())

    private fun policyFor(mode: CompressionMode): Policy =
        Policy.forMode(mode, Build.VERSION.SDK_INT)
            .copy(videoCodec = currentVideoCodec())

    override fun onCleared() {
        try {
            getApplication<Application>().contentResolver.unregisterContentObserver(observer)
        } catch (_: Exception) {
            // Nothing useful to do while tearing down.
        }
        super.onCleared()
    }

    private companion object {
        const val SILENT_RESCAN_DELAY_MS = 1_200L
    }
}
