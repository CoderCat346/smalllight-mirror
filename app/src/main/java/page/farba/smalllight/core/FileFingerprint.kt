package page.farba.smalllight.core

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Cheap content identity from a file's size and its first/last 1 MiB
 * (ADR 0003). Pure JDK so it is testable without a device and usable by the
 * journal, the scanner and tests alike.
 */
object FileFingerprint {

    const val SAMPLE_BYTES = 1024 * 1024L

    /** Reads at most 2 MiB regardless of file size. Returns `size:sha256hex`. */
    fun compute(file: File): String {
        val size = file.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            if (size <= SAMPLE_BYTES * 2) {
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            } else {
                var remaining = SAMPLE_BYTES
                while (remaining > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    remaining -= read
                }
                input.channel.position(size - SAMPLE_BYTES)
                remaining = SAMPLE_BYTES
                while (remaining > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    remaining -= read
                }
            }
        }
        return "$size:${hex(digest)}"
    }

    /**
     * Full-content SHA-256 identity (`size:hex`) used for duplicate removal
     * (ADR 0015). Unlike [compute], bytes in the middle count: deleting a file
     * is irreversible, so "same size and same ends" is not enough.
     */
    fun computeFull(file: File): String {
        val size = file.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return "$size:${hex(digest)}"
    }

    private fun hex(digest: MessageDigest): String =
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}
