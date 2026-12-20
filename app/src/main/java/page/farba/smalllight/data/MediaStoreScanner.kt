package page.farba.smalllight.data

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import page.farba.smalllight.core.LibrarySnapshot
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import java.io.File

/**
 * Reads the library out of MediaStore: images, videos and PDFs, on every
 * external volume (the shared storage and any mounted SD card).
 *
 * Three queries against the typed collections rather than one against the
 * generic files view — each collection knows its own columns on every API
 * level we support (26–37), so nothing here relies on columns that may only
 * exist on newer providers. PDF rows are searched in the files collection
 * because no typed PDF collection exists.
 *
 * This is read-only. It never touches a file, and it needs All-files access
 * (or legacy read permission) to see rows belonging to other apps.
 */
class MediaStoreScanner(private val context: Context) {

    data class Result(
        val candidates: List<MediaCandidate>,
        val snapshot: LibrarySnapshot,
    )

    suspend fun scan(): Result = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val out = ArrayList<MediaCandidate>()

        for (volume in externalVolumes()) {
            queryImages(resolver, volume, out)
            queryVideos(resolver, volume, out)
            // PDF indexing varies across OEM providers; a failure here must
            // not sink the whole scan, so it is tolerated and simply yields
            // fewer PDFs on that volume.
            runCatching { queryPdfs(resolver, volume, out) }
        }

        Result(candidates = out, snapshot = LibrarySnapshot.from(out))
    }

    private fun externalVolumes(): List<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val volumes = MediaStore.getExternalVolumeNames(context)
            if (volumes.isNotEmpty()) return volumes.toList()
        }
        return listOf(MediaStore.VOLUME_EXTERNAL)
    }

    private fun imagesUri(volume: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(volume)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

    private fun videosUri(volume: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(volume)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

    private fun filesUri(volume: String): Uri = MediaStore.Files.getContentUri(volume)

    @Suppress("DEPRECATION") // DATA is deprecated but is the reliable path with All-files access.
    private fun queryImages(resolver: ContentResolver, volume: String, out: MutableList<MediaCandidate>) {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
        )
        resolver.query(
            imagesUri(volume),
            projection,
            "${MediaStore.Images.Media.SIZE} > 0",
            null,
            null,
        )?.use { cursor ->
            val cols = Columns(cursor)
            while (cursor.moveToNext()) {
                val path = cursor.stringOrNull(cols.path) ?: continue
                if (isExcludedPath(path)) continue
                out += MediaCandidate(
                    id = cursor.longAt(cols.id),
                    path = path,
                    displayName = cursor.stringOrNull(cols.name) ?: File(path).name,
                    sizeBytes = cursor.longAt(cols.size),
                    kind = MediaKind.Image,
                    mimeType = cursor.stringOrNull(cols.mime) ?: "image/*",
                    dateModifiedSeconds = cursor.longAt(cols.modified),
                    width = cursor.intAt(cols.width),
                    height = cursor.intAt(cols.height),
                    durationMs = 0L,
                    volume = volume,
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun queryVideos(resolver: ContentResolver, volume: String, out: MutableList<MediaCandidate>) {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
        )
        resolver.query(
            videosUri(volume),
            projection,
            "${MediaStore.Video.Media.SIZE} > 0",
            null,
            null,
        )?.use { cursor ->
            val cols = Columns(cursor)
            while (cursor.moveToNext()) {
                val path = cursor.stringOrNull(cols.path) ?: continue
                if (isExcludedPath(path)) continue
                out += MediaCandidate(
                    id = cursor.longAt(cols.id),
                    path = path,
                    displayName = cursor.stringOrNull(cols.name) ?: File(path).name,
                    sizeBytes = cursor.longAt(cols.size),
                    kind = MediaKind.Video,
                    mimeType = cursor.stringOrNull(cols.mime) ?: "video/*",
                    dateModifiedSeconds = cursor.longAt(cols.modified),
                    width = cursor.intAt(cols.width),
                    height = cursor.intAt(cols.height),
                    durationMs = cursor.longAt(cols.duration),
                    volume = volume,
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun queryPdfs(resolver: ContentResolver, volume: String, out: MutableList<MediaCandidate>) {
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA,
        )
        val selection = "${MediaStore.Files.FileColumns.SIZE} > 0 AND " +
            "(${MediaStore.Files.FileColumns.MIME_TYPE} = ? OR " +
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?)"
        resolver.query(
            filesUri(volume),
            projection,
            selection,
            arrayOf("application/pdf", "%.pdf"),
            null,
        )?.use { cursor ->
            val cols = Columns(cursor)
            while (cursor.moveToNext()) {
                val path = cursor.stringOrNull(cols.path) ?: continue
                if (isExcludedPath(path)) continue
                out += MediaCandidate(
                    id = cursor.longAt(cols.id),
                    path = path,
                    displayName = cursor.stringOrNull(cols.name) ?: File(path).name,
                    sizeBytes = cursor.longAt(cols.size),
                    kind = MediaKind.Pdf,
                    mimeType = "application/pdf",
                    dateModifiedSeconds = cursor.longAt(cols.modified),
                    width = 0,
                    height = 0,
                    durationMs = 0L,
                    volume = volume,
                )
            }
        }
    }

    private fun isExcludedPath(path: String): Boolean =
        path.contains("/Android/data/") ||
            path.contains("/Android/obb/") ||
            path.endsWith(".smalllight.tmp")

    /** Cached column indices for one cursor. Absent optional columns are -1. */
    private class Columns(cursor: Cursor) {
        val id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val name = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val size = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val modified = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
        val mime = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val path = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
        val width = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
        val height = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
        val duration = cursor.getColumnIndex("duration")
    }

    private companion object {
        fun Cursor.stringOrNull(index: Int): String? =
            if (index >= 0 && !isNull(index)) getString(index) else null

        fun Cursor.longAt(index: Int): Long =
            if (index >= 0 && !isNull(index)) getLong(index) else 0L

        fun Cursor.intAt(index: Int): Int =
            if (index >= 0 && !isNull(index)) getInt(index) else 0
    }
}
