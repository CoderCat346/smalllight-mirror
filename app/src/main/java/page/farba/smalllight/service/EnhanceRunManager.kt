package page.farba.smalllight.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import page.farba.smalllight.core.RunGuards

/** One picked file for Big Light, as handed to the service. */
data class EnhanceItem(
    val uri: String,
    val displayName: String,
)

data class EnhancedOutput(
    val sourceName: String,
    val outputPath: String,
    val sourceBytes: Long,
    val outputBytes: Long,
)

data class EnhanceProgress(
    val total: Int = 0,
    val processed: Int = 0,
    val enhanced: Int = 0,
    val failed: Int = 0,
    val currentName: String? = null,
    val paused: RunGuards.PauseReason? = null,
)

/**
 * State of a Big Light run, shared between [EnhanceService] and the Big Light
 * screen. Like [CompressionRunManager] it is a process-wide singleton: a run
 * that dies with the process simply stops, and nothing was overwritten.
 */
sealed interface EnhanceState {
    data object Idle : EnhanceState
    data class Running(val progress: EnhanceProgress) : EnhanceState
    data class Finished(
        val total: Int,
        val enhanced: Int,
        val failed: Int,
        val cancelled: Boolean,
        val outputs: List<EnhancedOutput>,
        val errorMessage: String? = null,
    ) : EnhanceState
}

object EnhanceRunManager {

    private val _state = MutableStateFlow<EnhanceState>(EnhanceState.Idle)
    val state: StateFlow<EnhanceState> = _state.asStateFlow()

    private val lock = Any()

    @Volatile
    private var cancelRequested: Boolean = false

    @Volatile
    private var outputs: MutableList<EnhancedOutput> = mutableListOf()

    val isCancelRequested: Boolean get() = cancelRequested

    /** UI thread right before starting the service: refuses a double start. */
    fun markStarting(total: Int): Boolean = synchronized(lock) {
        val current = _state.value
        if (current is EnhanceState.Running) return false
        cancelRequested = false
        outputs = mutableListOf()
        _state.value = EnhanceState.Running(EnhanceProgress(total = total))
        true
    }

    fun ensureRunning(total: Int) = synchronized(lock) {
        if (_state.value !is EnhanceState.Running) {
            cancelRequested = false
            outputs = mutableListOf()
            _state.value = EnhanceState.Running(EnhanceProgress(total = total))
        }
    }

    fun publish(progress: EnhanceProgress) {
        if (_state.value is EnhanceState.Running) {
            _state.value = EnhanceState.Running(progress)
        }
    }

    fun addOutput(output: EnhancedOutput) {
        synchronized(lock) { outputs.add(output) }
    }

    fun finish(
        total: Int,
        enhanced: Int,
        failed: Int,
        cancelled: Boolean,
        errorMessage: String? = null,
    ) = synchronized(lock) {
        val collected = outputs.toList()
        cancelRequested = false
        _state.value = EnhanceState.Finished(
            total = total,
            enhanced = enhanced,
            failed = failed,
            cancelled = cancelled,
            outputs = collected,
            errorMessage = errorMessage,
        )
    }

    fun requestCancel() {
        cancelRequested = true
    }

    fun dismissFinished() = synchronized(lock) {
        if (_state.value is EnhanceState.Finished) _state.value = EnhanceState.Idle
    }
}
