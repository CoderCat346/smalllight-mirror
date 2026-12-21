package page.farba.smalllight.data

import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Local-only output locations chosen for duplicate maps and diagnostics
 * reports (ADR 0015, 0016): `Documents/Small Light/`. Files are written to a
 * sibling temp, fsynced, then atomically renamed so a kill never leaves a
 * half-written map or report.
 */
object LocalFiles {

    fun documentsRoot(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        "Small Light",
    )

    fun reportsDir(): File = File(documentsRoot(), "reports")

    fun timestamp(epochMillis: Long = System.currentTimeMillis()): String =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMillis))

    fun isoNow(epochMillis: Long = System.currentTimeMillis()): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMillis))

    fun writeTextAtomic(target: File, text: String) {
        val parent = target.parentFile
            ?: throw IOException("Output path has no folder: ${target.path}")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Could not create folder: ${parent.absolutePath}")
        }
        if (!parent.isDirectory) throw IOException("Not a folder: ${parent.absolutePath}")
        val temp = File(parent, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.flush()
                output.fd.sync()
            }
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (e: Exception) {
            temp.delete()
            throw if (e is IOException) e else IOException(e.message ?: "Could not write ${target.name}", e)
        }
    }
}
