package page.farba.smalllight.engine

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Same-directory rename with the one fallback Java allows when the FS lacks it. */
internal object AtomicFiles {
    fun move(from: File, to: File, replace: Boolean) {
        val options = if (replace) {
            arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            arrayOf(StandardCopyOption.ATOMIC_MOVE)
        }
        try {
            Files.move(from.toPath(), to.toPath(), *options)
        } catch (_: AtomicMoveNotSupportedException) {
            val fallback = if (replace) {
                arrayOf(StandardCopyOption.REPLACE_EXISTING)
            } else {
                emptyArray()
            }
            Files.move(from.toPath(), to.toPath(), *fallback)
        }
    }
}
