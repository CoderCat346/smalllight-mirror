package page.farba.smalllight.core

import java.util.Locale

/**
 * Human-readable byte counts for the UI. Pure Kotlin, no Android types, so it
 * sits in `core/` and is tested on the JVM.
 *
 * One decimal below 10 so "1.4 GB" is distinguishable from "2.1 GB"; whole
 * numbers above that, because decimals stop being useful once the figure is
 * large. Locale.ROOT keeps the decimal point stable in every language.
 */
object SizeFormat {
    private val units = listOf("KB", "MB", "GB", "TB")

    fun format(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"

        var value = bytes.toDouble() / 1024.0
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }

        val pattern = if (value < 10.0) "%.1f" else "%.0f"
        return String.format(Locale.ROOT, pattern, value) + " " + units[unitIndex]
    }
}
