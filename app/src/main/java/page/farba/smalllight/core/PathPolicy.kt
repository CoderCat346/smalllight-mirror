package page.farba.smalllight.core

/**
 * Path-level safety rules. Pure string/File-free logic so both the scanner
 * and the replace pipeline can share it, and so it is unit-tested on the JVM
 * (ADR 0003, 0005).
 */
object PathPolicy {

    const val TEMP_SUFFIX = ".smalllight.tmp"

    /**
     * Directories we must never touch:
     * - Android/data and Android/obb are inaccessible on Android 11+ and
     *   owned by other apps;
     * - our own temp files, even if MediaStore indexed one mid-run.
     */
    fun isExcluded(path: String): Boolean =
        path.contains("/Android/data/") ||
            path.contains("/Android/obb/") ||
            path.endsWith(TEMP_SUFFIX)

    /** `<dir>/.<name>.smalllight.tmp` — same directory, so rename is atomic. */
    fun tempPathFor(originalPath: String): String {
        val slash = originalPath.lastIndexOf('/')
        return if (slash >= 0) {
            val dir = originalPath.substring(0, slash + 1)
            val name = originalPath.substring(slash + 1)
            "$dir.$name$TEMP_SUFFIX"
        } else {
            ".$originalPath$TEMP_SUFFIX"
        }
    }

    fun directoryOf(path: String): String {
        val slash = path.lastIndexOf('/')
        return if (slash >= 0) path.substring(0, slash) else ""
    }

    fun fileNameOf(path: String): String {
        val slash = path.lastIndexOf('/')
        return if (slash >= 0) path.substring(slash + 1) else path
    }

    /** Replaces the final extension, or appends one when there is none. */
    fun replaceExtension(path: String, extension: String): String {
        val slash = path.lastIndexOf('/')
        val dot = path.lastIndexOf('.')
        val base = if (dot > slash + 1) path.substring(0, dot) else path
        return "$base.$extension"
    }

    /**
     * Where an image's WebP output should go: same name with `.webp`, unless
     * that path is taken by another file (or is already the source itself),
     * in which case a `-1`, `-2`, … suffix is chosen. Never returns an
     * existing file other than [sourcePath] itself.
     */
    fun targetPathForImage(sourcePath: String, exists: (String) -> Boolean): String {
        val desired = replaceExtension(sourcePath, ImageTargets.OUTPUT_EXTENSION)
        if (desired == sourcePath || !exists(desired)) return desired
        val dir = directoryOf(sourcePath)
        val desiredName = fileNameOf(desired)
        val base = desiredName.removeSuffix(".${ImageTargets.OUTPUT_EXTENSION}")
        var n = 1
        while (true) {
            val name = "$base-$n.${ImageTargets.OUTPUT_EXTENSION}"
            val candidate = if (dir.isEmpty()) name else "$dir/$name"
            if (!exists(candidate)) return candidate
            n++
        }
    }
}
