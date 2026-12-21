package page.farba.smalllight.core

/**
 * The optional `.txt` map that records where removed duplicate copies used to
 * be and which copy was kept (ADR 0015). Pure Kotlin so the exact text is
 * unit-tested.
 */
data class DuplicateMapEntry(
    val keptPath: String,
    val removedPaths: List<String>,
    val sizeBytes: Long,
    val hash: String? = null,
)

object DuplicateMap {

    fun fileName(timestamp: String): String = "duplicate-map-$timestamp.txt"

    fun render(
        entries: List<DuplicateMapEntry>,
        generatedAt: String,
        removedCount: Int = entries.sumOf { it.removedPaths.size },
        removedBytes: Long = entries.sumOf { it.sizeBytes * it.removedPaths.size },
    ): String {
        val out = StringBuilder()
        out.appendLine("Small Light duplicate map")
        out.appendLine("Generated: $generatedAt")
        out.appendLine("Removed $removedCount identical copies, freeing $removedBytes bytes.")
        out.appendLine("Each kept location below is the only remaining copy of that file.")
        out.appendLine()
        if (entries.isEmpty()) {
            out.appendLine("No duplicate copies have been removed yet.")
            return out.toString()
        }
        for (entry in entries) {
            out.appendLine("Kept: ${cleanPath(entry.keptPath)}")
            out.appendLine("Removed:")
            for (removed in entry.removedPaths) {
                out.appendLine("  ${cleanPath(removed)}")
            }
            if (entry.hash != null) {
                out.appendLine("Identity: ${cleanPath(entry.hash)}")
            }
            out.appendLine()
        }
        return out.toString()
    }

    private fun cleanPath(value: String): String = value
        .replace('\n', ' ')
        .replace('\r', ' ')
}
