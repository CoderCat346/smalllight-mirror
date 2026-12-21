package page.farba.smalllight.ui.biglight

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import page.farba.smalllight.service.EnhanceItem
import page.farba.smalllight.service.EnhanceRunManager
import page.farba.smalllight.service.EnhanceService
import page.farba.smalllight.service.EnhanceState

data class PickedPhoto(
    val uri: String,
    val displayName: String,
    val sizeBytes: Long,
)

/**
 * Holds the user's Big Light picker selection and forwards start/cancel to
 * [EnhanceService]. The selection is local to the screen on purpose: Big Light
 * only ever processes what the user has just picked (ADR 0013).
 */
class BigLightViewModel(application: Application) : AndroidViewModel(application) {

    val runState: StateFlow<EnhanceState> = EnhanceRunManager.state

    private val _picked = MutableStateFlow<List<PickedPhoto>>(emptyList())
    val picked: StateFlow<List<PickedPhoto>> = _picked.asStateFlow()

    fun addPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri -> describe(uri) }
            }
            val existing = _picked.value.map { it.uri }.toSet()
            _picked.value = _picked.value + resolved.filter { it.uri !in existing }
        }
    }

    fun remove(uri: String) {
        _picked.value = _picked.value.filterNot { it.uri == uri }
    }

    fun clear() {
        _picked.value = emptyList()
    }

    fun start() {
        val items = _picked.value
        if (items.isEmpty()) return
        if (!EnhanceRunManager.markStarting(items.size)) return
        try {
            EnhanceService.start(
                getApplication(),
                items.map { EnhanceItem(uri = it.uri, displayName = it.displayName) },
            )
        } catch (e: Exception) {
            EnhanceRunManager.finish(
                total = items.size,
                enhanced = 0,
                failed = 0,
                cancelled = false,
                errorMessage = e.message ?: "Could not start Big Light",
            )
        }
    }

    fun cancel() {
        EnhanceRunManager.requestCancel()
    }

    fun dismissFinished() {
        EnhanceRunManager.dismissFinished()
    }

    private fun describe(uri: Uri): PickedPhoto? {
        val resolver = getApplication<Application>().contentResolver
        var name: String? = null
        var size: Long = 0L
        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        name = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to the URI's last segment as a name.
        }
        val displayName = name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "photo"
        return PickedPhoto(uri = uri.toString(), displayName = displayName, sizeBytes = size)
    }
}
