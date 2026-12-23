package page.farba.smalllight.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.RunGuards
import page.farba.smalllight.core.VideoCodec

/** Options for one compression run: opt-in duplicates and video codec (ADR 0015, 0017). */
data class CompressionOptions(
    val removeDuplicates: Boolean = false,
    val writeDuplicateMap: Boolean = false,
    val videoCodec: VideoCodec = VideoCodec.H264,
)

/** Snapshot of one active run, updated by [CompressionService] after each file. */
data class RunProgress(
    val mode: CompressionMode,
    val total: Int = 0,
    val processed: Int = 0,
    val compressed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val bytesSaved: Long = 0L,
    val duplicatesRemoved: Int = 0,
    val duplicateBytesFreed: Long = 0L,
    val duplicateMapPath: String? = null,
    val currentName: String? = null,
    val paused: RunGuards.PauseReason? = null,
)

/**
 * State of the compression run, shared between the foreground service (which
 * writes it) and Home (which shows it and sends pause/resume/cancel requests).
 *
 * Deliberately a process-wide singleton: the service and the UI run in the
 * same process, and state does not need to survive process death — the
 * journal is what makes a killed run safe to retry (ADR 0005, 0011).
 */
sealed interface RunState {
    data object Idle : RunState
    data class Starting(
        val mode: CompressionMode,
        val options: CompressionOptions = CompressionOptions(),
    ) : RunState
    data class Running(val progress: RunProgress) : RunState
    data class Finished(
        val mode: CompressionMode,
        val total: Int,
        val compressed: Int,
        val skipped: Int,
        val failed: Int,
        val bytesSaved: Long,
        val cancelled: Boolean = false,
        val warnings: Int = 0,
        val lastWarning: String? = null,
        val errorMessage: String? = null,
        val duplicatesRemoved: Int = 0,
        val duplicateBytesFreed: Long = 0L,
        val duplicateMapPath: String? = null,
    ) : RunState
}

object CompressionRunManager {

    private val _state = MutableStateFlow<RunState>(RunState.Idle)
    val state: StateFlow<RunState> = _state.asStateFlow()

    private val lock = Any()

    @Volatile
    private var cancelRequested: Boolean = false

    @Volatile
    private var userPaused: Boolean = false

    val isCancelRequested: Boolean get() = cancelRequested
    val isUserPaused: Boolean get() = userPaused

    /**
     * Called on the UI thread right before startForegroundService so a double
     * tap cannot start two runs while the service is still coming up.
     */
    fun markStarting(
        mode: CompressionMode,
        options: CompressionOptions = CompressionOptions(),
    ): Boolean = synchronized(lock) {
        when (_state.value) {
            is RunState.Idle, is RunState.Finished -> {
                cancelRequested = false
                userPaused = false
                _state.value = RunState.Starting(mode, options)
                true
            }

            else -> false
        }
    }

    /** Service side: make sure a Starting state exists even if the UI path was bypassed. */
    fun ensureStarting(
        mode: CompressionMode,
        options: CompressionOptions = CompressionOptions(),
    ) = synchronized(lock) {
        if (_state.value !is RunState.Starting) {
            cancelRequested = false
            userPaused = false
            _state.value = RunState.Starting(mode, options)
        }
    }

    fun publish(progress: RunProgress) {
        val current = _state.value
        if (current is RunState.Starting || current is RunState.Running) {
            _state.value = RunState.Running(progress)
        }
    }

    fun finish(
        mode: CompressionMode,
        total: Int,
        compressed: Int,
        skipped: Int,
        failed: Int,
        bytesSaved: Long,
        cancelled: Boolean,
        warnings: Int,
        lastWarning: String?,
        errorMessage: String?,
        duplicatesRemoved: Int = 0,
        duplicateBytesFreed: Long = 0L,
        duplicateMapPath: String? = null,
    ) = synchronized(lock) {
        cancelRequested = false
        userPaused = false
        _state.value = RunState.Finished(
            mode = mode,
            total = total,
            compressed = compressed,
            skipped = skipped,
            failed = failed,
            bytesSaved = bytesSaved,
            cancelled = cancelled,
            warnings = warnings,
            lastWarning = lastWarning,
            errorMessage = errorMessage,
            duplicatesRemoved = duplicatesRemoved,
            duplicateBytesFreed = duplicateBytesFreed,
            duplicateMapPath = duplicateMapPath,
        )
    }

    fun startFailed(message: String?) = synchronized(lock) {
        val mode = (_state.value as? RunState.Starting)?.mode ?: CompressionMode.SpaceSaver
        cancelRequested = false
        userPaused = false
        _state.value = RunState.Finished(
            mode = mode,
            total = 0,
            compressed = 0,
            skipped = 0,
            failed = 0,
            bytesSaved = 0L,
            cancelled = false,
            warnings = 0,
            lastWarning = null,
            errorMessage = message ?: "Could not start compression",
        )
    }

    fun requestPause() {
        if (_state.value is RunState.Running) userPaused = true
    }

    fun requestResume() {
        userPaused = false
    }

    fun requestCancel() {
        cancelRequested = true
        userPaused = false
    }

    fun dismissFinished() = synchronized(lock) {
        if (_state.value is RunState.Finished) _state.value = RunState.Idle
    }
}
