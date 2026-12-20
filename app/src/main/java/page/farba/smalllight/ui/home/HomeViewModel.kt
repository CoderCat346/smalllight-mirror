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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.LibrarySnapshot
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.Plan
import page.farba.smalllight.core.Planner
import page.farba.smalllight.core.Policy
import page.farba.smalllight.data.MediaStoreScanner
import page.farba.smalllight.data.StorageAccess

sealed interface HomeUiState {
    data object NeedsPermission : HomeUiState
    data object Scanning : HomeUiState
    data class Ready(val plan: Plan) : HomeUiState
    data class Failed(val message: String) : HomeUiState
}

/**
 * Owns the read-only scan: permission state, MediaStore snapshot, the current
 * plan, and a content observer that re-plans quietly when the library changes.
 *
 * Nothing here writes to a file. The engine milestone will sit behind the same
 * state machine.
 */
class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val planner = Planner()
    private val scanner = MediaStoreScanner(application)

    private val _mode = MutableStateFlow(CompressionMode.SpaceSaver)
    val mode: StateFlow<CompressionMode> = _mode.asStateFlow()

    private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.NeedsPermission)
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var candidates: List<MediaCandidate> = emptyList()
    private var snapshot: LibrarySnapshot? = null
    private var dirty = false

    private var scanJob: Job? = null
    private var silentJob: Job? = null
    private var planJob: Job? = null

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
    }

    /** Called when Home resumes, including when returning from the Settings screen. */
    fun onResume() {
        if (!StorageAccess.isGranted(getApplication())) {
            if (_uiState.value !is HomeUiState.NeedsPermission) {
                _uiState.value = HomeUiState.NeedsPermission
            }
            return
        }
        when (_uiState.value) {
            is HomeUiState.NeedsPermission, is HomeUiState.Failed -> refresh()
            is HomeUiState.Ready -> if (dirty) refresh()
            is HomeUiState.Scanning -> Unit
        }
    }

    /** Full, visible scan. */
    fun refresh() {
        silentJob?.cancel()
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            if (!StorageAccess.isGranted(getApplication())) {
                _uiState.value = HomeUiState.NeedsPermission
                return@launch
            }
            _uiState.value = HomeUiState.Scanning
            try {
                val result = scanner.scan()
                val policy = policyFor(_mode.value)
                val plan = withContext(Dispatchers.Default) {
                    planner.plan(result.candidates, policy)
                }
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
            val policy = policyFor(_mode.value)
            val plan = withContext(Dispatchers.Default) {
                planner.plan(currentCandidates, policy)
            }
            if (_uiState.value is HomeUiState.Ready) {
                _uiState.value = HomeUiState.Ready(plan)
            }
        }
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
            val policy = policyFor(_mode.value)
            val plan = withContext(Dispatchers.Default) {
                planner.plan(result.candidates, policy)
            }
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

    private fun policyFor(mode: CompressionMode): Policy =
        Policy.forMode(mode, Build.VERSION.SDK_INT)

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
