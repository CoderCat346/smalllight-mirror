package page.farba.smalllight

import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import page.farba.smalllight.data.StorageAccess
import java.io.File

/**
 * Shared helpers for tests that need All-files storage or real MediaStore
 * rows. They grant the access the test APK needs and clean up every row and
 * file they create.
 */
object DeviceTestSupport {

    fun requireStorageAccess(context: Context = TestFixtures.targetContext()) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                shell(instrumentation, "appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
                repeat(20) {
                    if (Environment.isExternalStorageManager()) return@repeat
                    Thread.sleep(100)
                }
            }
        } else {
            shell(instrumentation, "pm grant ${context.packageName} android.permission.READ_EXTERNAL_STORAGE")
            shell(instrumentation, "pm grant ${context.packageName} android.permission.WRITE_EXTERNAL_STORAGE")
        }
        assertTrue(
            "Storage access is required for this instrumented test (state=${StorageAccess.state(context)})",
            StorageAccess.isGranted(context),
        )
    }

    private fun shell(instrumentation: Instrumentation, command: String) {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
    }

    fun newSharedDir(label: String): File {
        val base = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "SmallLightTest",
        )
        val dir = File(base, "$label-${System.nanoTime()}")
        assertTrue("Could not create ${dir.absolutePath}", dir.exists() || dir.mkdirs())
        return dir
    }

    fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }

    data class ImageRow(
        val uri: Uri,
        val id: Long,
        val displayName: String?,
        val data: String?,
        val size: Long,
        val dateModified: Long,
        val dateTaken: Long?,
        val dateAdded: Long?,
        val mimeType: String?,
        val width: Int,
        val height: Int,
        val isPending: Int?,
    ) {
        val path: String get() = requireNotNull(data) { "MediaStore row $id has no DATA path" }
    }

    fun imagesCollection(volume: String = MediaStore.VOLUME_EXTERNAL_PRIMARY): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(volume)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

    fun storageVolume(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.VOLUME_EXTERNAL_PRIMARY
        } else {
            @Suppress("DEPRECATION")
            "external"
        }

    @Suppress("DEPRECATION")
    fun insertImageRow(
        context: Context,
        displayName: String,
        relativePath: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
        dateTaken: Long? = null,
        dateAdded: Long? = null,
    ): ImageRow {
        val resolver = context.contentResolver
        val collection = imagesCollection()
        val normalizedRelative = relativePath.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val dir = File(Environment.getExternalStorageDirectory(), normalizedRelative)
            assertTrue(dir.exists() || dir.mkdirs())
            File(dir, displayName).writeBytes(bytes)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, normalizedRelative)
            } else {
                put(
                    MediaStore.MediaColumns.DATA,
                    File(File(Environment.getExternalStorageDirectory(), normalizedRelative), displayName).absolutePath,
                )
            }
            if (dateTaken != null) {
                put(MediaStore.Images.ImageColumns.DATE_TAKEN, dateTaken)
            }
            if (dateAdded != null) {
                put(MediaStore.Images.ImageColumns.DATE_ADDED, dateAdded)
            }
        }
        val uri = resolver.insert(collection, values)
            ?: throw AssertionError("MediaStore refused to insert $displayName")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.openOutputStream(uri)?.use { output ->
                    output.write(bytes)
                    output.flush()
                } ?: throw AssertionError("MediaStore returned no output stream for $uri")
            }
            val afterWrite = queryImageRow(context, uri)
                ?: throw AssertionError("Inserted row $uri disappeared")
            val update = ContentValues().apply {
                put(MediaStore.MediaColumns.SIZE, bytes.size.toLong())
                put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000L)
                if (dateTaken != null) put(MediaStore.Images.ImageColumns.DATE_TAKEN, dateTaken)
                if (dateAdded != null) put(MediaStore.Images.ImageColumns.DATE_ADDED, dateAdded)
            }
            resolver.update(uri, update, null, null)
            return queryImageRow(context, uri) ?: afterWrite
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    fun queryImageRow(context: Context, uri: Uri): ImageRow? {
        val resolver = context.contentResolver
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATA)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.Images.ImageColumns.DATE_TAKEN)
            add(MediaStore.Images.ImageColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.IS_PENDING)
            }
        }.toTypedArray()
        return try {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                fun string(name: String): String? {
                    val index = cursor.getColumnIndex(name)
                    return if (index >= 0 && !cursor.isNull(index)) cursor.getString(index) else null
                }
                fun long(name: String): Long? {
                    val index = cursor.getColumnIndex(name)
                    return if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else null
                }
                ImageRow(
                    uri = uri,
                    id = long(MediaStore.MediaColumns._ID) ?: ContentUris.parseId(uri),
                    displayName = string(MediaStore.MediaColumns.DISPLAY_NAME),
                    data = string(MediaStore.MediaColumns.DATA),
                    size = long(MediaStore.MediaColumns.SIZE) ?: 0L,
                    dateModified = long(MediaStore.MediaColumns.DATE_MODIFIED) ?: 0L,
                    dateTaken = long(MediaStore.Images.ImageColumns.DATE_TAKEN),
                    dateAdded = long(MediaStore.Images.ImageColumns.DATE_ADDED),
                    mimeType = string(MediaStore.MediaColumns.MIME_TYPE),
                    width = (long(MediaStore.MediaColumns.WIDTH) ?: 0L).toInt(),
                    height = (long(MediaStore.MediaColumns.HEIGHT) ?: 0L).toInt(),
                    isPending = long(MediaStore.MediaColumns.IS_PENDING)?.toInt(),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun queryImageRowById(context: Context, id: Long): ImageRow? =
        queryImageRow(context, ContentUris.withAppendedId(imagesCollection(), id))

    @Suppress("DEPRECATION")
    fun findImageRowByPath(context: Context, path: String): ImageRow? {
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        return try {
            context.contentResolver.query(
                imagesCollection(),
                projection,
                "${MediaStore.MediaColumns.DATA} = ?",
                arrayOf(path),
                null,
            )?.use { cursor ->
                if (!cursor.moveToNext()) return@use null
                queryImageRowById(context, cursor.getLong(0))
            }
        } catch (_: Exception) {
            null
        }
    }

    fun deleteImageRow(context: Context, uri: Uri) {
        runCatching { context.contentResolver.delete(uri, null, null) }
    }

    @Suppress("DEPRECATION")
    fun deleteImageRowsUnder(context: Context, pathPrefix: String) {
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA)
        try {
            resolver.query(
                imagesCollection(),
                projection,
                "${MediaStore.MediaColumns.DATA} LIKE ?",
                arrayOf("$pathPrefix%"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    runCatching {
                        resolver.delete(
                            ContentUris.withAppendedId(imagesCollection(), id),
                            null,
                            null,
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Teardown is best effort.
        }
    }
}
