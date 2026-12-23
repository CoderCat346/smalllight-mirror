package page.farba.smalllight.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import java.io.File

/**
 * Keeps MediaStore in step with a file that the engine replaced (ADR 0005).
 *
 * Replacing bytes at the same path updates the existing row in place.
 * Changing the extension (`.jpg` → `.webp`) inserts a new row with the old
 * row's DATE_TAKEN/DATE_ADDED and deletes the old one, because MediaStore
 * may key buckets and thumbnails on the row/name. If the provider refuses,
 * we ask the media scanner to rebuild the row rather than silently leaving a
 * stale one and report a warning; the file itself is already safe.
 */
class MediaStoreReconciler(private val context: Context) {

    data class Result(val updated: Boolean, val warning: String? = null)

    @Suppress("DEPRECATION")
    fun reconcile(
        volume: String,
        candidateId: Long?,
        sourcePath: String,
        targetPath: String,
        outputBytes: Long,
        width: Int,
        height: Int,
        modifiedSeconds: Long,
    ): Result {
        val resolver = context.contentResolver
        val collection = imagesCollection(volume)
        val old = findOldRow(resolver, collection, candidateId, sourcePath)

        if (targetPath == sourcePath) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.SIZE, outputBytes)
                put(MediaStore.MediaColumns.DATE_MODIFIED, modifiedSeconds)
                put(MediaStore.MediaColumns.MIME_TYPE, outputMime)
                put(MediaStore.MediaColumns.WIDTH, width)
                put(MediaStore.MediaColumns.HEIGHT, height)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
            }
            val rowUri = old?.uri ?: ContentUris.withAppendedId(collection, candidateId ?: -1L)
            val updated = try {
                if (old != null) resolver.update(rowUri, values, null, null) else 0
            } catch (_: Exception) {
                0
            }
            if (updated > 0) return Result(updated = true)

            // No row (or update refused): let the scanner create/refresh it.
            return rebuildRow(
                resolver,
                old,
                targetPath,
                outputMime,
                "MediaStore row was missing; asked the scanner to rebuild it",
            )
        }

        // Extension changed: insert new row, then remove the old one.
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, File(targetPath).name)
            put(MediaStore.MediaColumns.MIME_TYPE, outputMime)
            put(MediaStore.MediaColumns.SIZE, outputBytes)
            put(MediaStore.MediaColumns.DATE_MODIFIED, modifiedSeconds)
            put(MediaStore.MediaColumns.WIDTH, width)
            put(MediaStore.MediaColumns.HEIGHT, height)
            old?.dateTaken?.let { put(DATE_TAKEN_COLUMN, it) }
            put(MediaStore.MediaColumns.DATE_ADDED, old?.dateAdded ?: modifiedSeconds)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                relativePathFor(volume, targetPath)?.let {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, it)
                }
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            } else {
                put(MediaStore.MediaColumns.DATA, targetPath)
            }
        }

        val inserted = try {
            resolver.insert(collection, values)
        } catch (_: Exception) {
            null
        }
        if (inserted != null) {
            try {
                old?.uri?.let { resolver.delete(it, null, null) }
            } catch (_: Exception) {
                // The new row exists; a stale old row is cosmetic and gets
                // cleaned by the provider when it sees the missing file.
            }
            return Result(updated = true)
        }

        return rebuildRow(
            resolver,
            old,
            targetPath,
            outputMime,
            "MediaStore refused the new row; asked the scanner to rebuild it",
        )
    }

    /**
     * Video replacement (ADR 0005, 0017): MP4 inputs keep their path and row
     * in place; a container change inserts a `.mp4` row preserving the old
     * row's DATE_TAKEN/DATE_ADDED, bucket and relative path, then deletes the
     * old row. DURATION, dimensions, size and MIME are refreshed.
     */
    @Suppress("DEPRECATION")
    fun reconcileVideo(
        volume: String,
        candidateId: Long?,
        sourcePath: String,
        targetPath: String,
        outputBytes: Long,
        width: Int,
        height: Int,
        durationMs: Long,
        modifiedSeconds: Long,
    ): Result {
        val resolver = context.contentResolver
        val collection = videosCollection(volume)
        val old = findOldRow(resolver, collection, candidateId, sourcePath)

        if (targetPath == sourcePath) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.SIZE, outputBytes)
                put(MediaStore.MediaColumns.DATE_MODIFIED, modifiedSeconds)
                put(MediaStore.MediaColumns.MIME_TYPE, VIDEO_MIME)
                put(MediaStore.MediaColumns.WIDTH, width)
                put(MediaStore.MediaColumns.HEIGHT, height)
                put(DURATION_COLUMN, durationMs)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
            }
            val updated = try {
                if (old != null) resolver.update(old.uri, values, null, null) else 0
            } catch (_: Exception) {
                0
            }
            if (updated > 0) return Result(updated = true)

            return rebuildRow(
                resolver,
                old,
                targetPath,
                VIDEO_MIME,
                "MediaStore row was missing; asked the scanner to rebuild it",
            )
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, File(targetPath).name)
            put(MediaStore.MediaColumns.MIME_TYPE, VIDEO_MIME)
            put(MediaStore.MediaColumns.SIZE, outputBytes)
            put(MediaStore.MediaColumns.DATE_MODIFIED, modifiedSeconds)
            put(MediaStore.MediaColumns.WIDTH, width)
            put(MediaStore.MediaColumns.HEIGHT, height)
            put(DURATION_COLUMN, durationMs)
            old?.dateTaken?.let { put(DATE_TAKEN_COLUMN, it) }
            put(MediaStore.MediaColumns.DATE_ADDED, old?.dateAdded ?: modifiedSeconds)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                relativePathFor(volume, targetPath)?.let {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, it)
                }
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            } else {
                put(MediaStore.MediaColumns.DATA, targetPath)
            }
        }

        val inserted = try {
            resolver.insert(collection, values)
        } catch (_: Exception) {
            null
        }
        if (inserted != null) {
            try {
                old?.uri?.let { resolver.delete(it, null, null) }
            } catch (_: Exception) {
                // New row exists; a stale old row is cosmetic.
            }
            return Result(updated = true)
        }

        return rebuildRow(
            resolver,
            old,
            targetPath,
            VIDEO_MIME,
            "MediaStore refused the new row; asked the scanner to rebuild it",
        )
    }

    /**
     * Mark a row pending while its bytes are being swapped, so the gallery
     * does not read a half-replaced file. Best effort; failures are reported
     * through the reconcile result, never thrown at the engine.
     */
    fun markPending(volume: String, candidateId: Long?, pending: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || candidateId == null) return
        try {
            val uri = ContentUris.withAppendedId(imagesCollection(volume), candidateId)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0)
            }
            context.contentResolver.update(uri, values, null, null)
        } catch (_: Exception) {
            // The file pipeline is still safe; reconciliation will retry.
        }
    }

    /**
     * Same-path PDF replacement: the document stays in the Files collection
     * with its name, so only size, mtime and pending state change (ADR 0012).
     */
    fun reconcileDocument(
        volume: String,
        candidateId: Long?,
        sourcePath: String,
        outputBytes: Long,
        modifiedSeconds: Long,
    ): Result {
        val resolver = context.contentResolver
        val collection = documentsCollection(volume)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.SIZE, outputBytes)
            put(MediaStore.MediaColumns.DATE_MODIFIED, modifiedSeconds)
            put(MediaStore.MediaColumns.MIME_TYPE, DOCUMENT_MIME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
        }
        val rowUri = candidateId?.let { ContentUris.withAppendedId(collection, it) }
        val updated = try {
            if (rowUri != null) resolver.update(rowUri, values, null, null) else 0
        } catch (_: Exception) {
            0
        }
        if (updated > 0) return Result(updated = true)

        return try {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(sourcePath),
                arrayOf(DOCUMENT_MIME),
                null,
            )
            Result(
                updated = false,
                warning = "MediaStore row was missing; asked the scanner to rebuild it",
            )
        } catch (_: Exception) {
            Result(updated = false, warning = "MediaStore row could not be refreshed")
        }
    }

    /** Same as [markPending] for the Video collection (ADR 0017). */
    fun markPendingVideo(volume: String, candidateId: Long?, pending: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || candidateId == null) return
        try {
            val uri = ContentUris.withAppendedId(videosCollection(volume), candidateId)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0)
            }
            context.contentResolver.update(uri, values, null, null)
        } catch (_: Exception) {
            // The file pipeline is still safe; reconciliation will retry.
        }
    }

    fun markPendingDocument(volume: String, candidateId: Long?, pending: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || candidateId == null) return
        try {
            val uri = ContentUris.withAppendedId(documentsCollection(volume), candidateId)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0)
            }
            context.contentResolver.update(uri, values, null, null)
        } catch (_: Exception) {
            // Best effort; the atomic move is what keeps the file safe.
        }
    }

    data class DeleteResult(val deleted: Boolean, val warning: String? = null)

    /**
     * Remove a verified duplicate copy, preferring the MediaStore row delete
     * so galleries drop the item immediately, then falling back to unlinking
     * the file when the provider refuses (ADR 0015). A provider mismatch is
     * reported as a warning; the caller still knows whether the bytes went.
     */
    fun deleteDuplicate(candidate: MediaCandidate): DeleteResult {
        val file = File(candidate.path)
        if (!file.exists()) {
            return DeleteResult(deleted = false, warning = "Duplicate is no longer there")
        }
        val resolver = context.contentResolver
        val collection = when (candidate.kind) {
            MediaKind.Image -> imagesCollection(candidate.volume)
            MediaKind.Video -> videosCollection(candidate.volume)
            MediaKind.Pdf -> documentsCollection(candidate.volume)
        }
        var rowRemoved = false
        try {
            val rows = resolver.delete(
                ContentUris.withAppendedId(collection, candidate.id),
                null,
                null,
            )
            rowRemoved = rows > 0
        } catch (_: Exception) {
            // Fall through to unlinking the file directly; the file is what matters.
        }
        if (!file.exists()) {
            return DeleteResult(deleted = true, warning = null)
        }
        val unlinked = try {
            file.delete()
        } catch (_: Exception) {
            false
        }
        if (!unlinked) {
            return DeleteResult(
                deleted = false,
                warning = "Could not remove duplicate ${candidate.displayName}",
            )
        }
        if (!rowRemoved) {
            try {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(candidate.path),
                    arrayOf(candidate.mimeType),
                    null,
                )
            } catch (_: Exception) {
                // The file is gone; a stale row is all that remains.
            }
            return DeleteResult(
                deleted = true,
                warning = "Removed on disk, but MediaStore did not delete its entry",
            )
        }
        return DeleteResult(deleted = true, warning = null)
    }

    private fun videosCollection(volume: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(volume)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

    private fun documentsCollection(volume: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(volume)
        } else {
            MediaStore.Files.getContentUri("external")
        }

    private fun rebuildRow(
        resolver: android.content.ContentResolver,
        old: OldRow?,
        targetPath: String,
        mimeType: String,
        warning: String,
    ): Result {
        try {
            old?.uri?.let { resolver.delete(it, null, null) }
        } catch (_: Exception) {
            // Best effort.
        }
        MediaScannerConnection.scanFile(context, arrayOf(targetPath), arrayOf(mimeType), null)
        return Result(updated = false, warning = warning)
    }

    private fun imagesCollection(volume: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(volume)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

    private data class OldRow(
        val uri: Uri,
        val data: String?,
        val dateTaken: Long?,
        val dateAdded: Long?,
    )

    @Suppress("DEPRECATION")
    private fun findOldRow(
        resolver: android.content.ContentResolver,
        collection: Uri,
        candidateId: Long?,
        sourcePath: String,
    ): OldRow? {
        if (candidateId != null) {
            val byId = queryRow(resolver, ContentUris.withAppendedId(collection, candidateId))
            if (byId != null && (byId.data == null || byId.data == sourcePath)) return byId
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATA,
            DATE_TAKEN_COLUMN,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        return try {
            resolver.query(
                collection,
                projection,
                "${MediaStore.MediaColumns.DATA} = ?",
                arrayOf(sourcePath),
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val id = cursor.getLong(0)
                OldRow(
                    uri = ContentUris.withAppendedId(collection, id),
                    data = cursor.stringOrNull(1),
                    dateTaken = cursor.longOrNull(2),
                    dateAdded = cursor.longOrNull(3),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun queryRow(resolver: android.content.ContentResolver, uri: Uri): OldRow? {
        val projection = arrayOf(
            MediaStore.MediaColumns.DATA,
            DATE_TAKEN_COLUMN,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        return try {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                OldRow(
                    uri = uri,
                    data = cursor.stringOrNull(0),
                    dateTaken = cursor.longOrNull(1),
                    dateAdded = cursor.longOrNull(2),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun relativePathFor(volume: String, path: String): String? {
        val root = if (volume == MediaCandidate.VOLUME_EXTERNAL ||
            volume == MediaStore.VOLUME_EXTERNAL_PRIMARY
        ) {
            @Suppress("DEPRECATION")
            Environment.getExternalStorageDirectory().absolutePath
        } else {
            "/storage/$volume"
        }
        val dir = File(path).parent ?: return null
        if (dir != root && !dir.startsWith("$root/")) return null
        val relative = dir.removePrefix(root).trimStart('/')
        return if (relative.isEmpty()) "" else "$relative/"
    }

    private companion object {
        const val outputMime = "image/webp"
        const val DOCUMENT_MIME = "application/pdf"
        const val VIDEO_MIME = "video/mp4"
        const val DATE_TAKEN_COLUMN = "datetaken"
        const val DURATION_COLUMN = "duration"

        fun Cursor.stringOrNull(index: Int): String? =
            if (index >= 0 && !isNull(index)) getString(index) else null

        fun Cursor.longOrNull(index: Int): Long? =
            if (index >= 0 && !isNull(index)) getLong(index) else null
    }
}
