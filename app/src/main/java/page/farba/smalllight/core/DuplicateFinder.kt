package page.farba.smalllight.core

import java.io.File

/**
 * Exact duplicate groups for the opt-in duplicate pass (ADR 0015).
 *
 * A group only exists for files with the same size and the same full-content
 * SHA-256. The retained copy follows one deterministic rule (oldest modified
 * time, then shortest path, then lexical path) so the preview can show it and
 * a rerun chooses the same copy.
 */
data class DuplicateGroup(
    val hash: String,
    val sizeBytes: Long,
    val kept: MediaCandidate,
    val duplicates: List<MediaCandidate>,
) {
    val removedBytes: Long get() = duplicates.size.toLong() * sizeBytes
    val allPaths: List<String> get() = listOf(kept.path) + duplicates.map { it.path }
}

data class DuplicateScan(
    val groups: List<DuplicateGroup>,
    val cancelled: Boolean = false,
) {
    val copies: Int get() = groups.sumOf { it.duplicates.size }
    val bytes: Long get() = groups.sumOf { it.removedBytes }
}

/**
 * Pure duplicate finder: filesystem reads only, injectable hasher, no Android.
 * Cancellation is checked between files so the UI can stop a long check.
 */
class DuplicateFinder(
    private val fullHash: (File) -> String = { FileFingerprint.computeFull(it) },
) {

    fun find(
        candidates: List<MediaCandidate>,
        isCancelled: () -> Boolean = { false },
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> },
    ): DuplicateScan {
        val bySize = candidates
            .filter { it.sizeBytes > 0L }
            .groupBy { it.sizeBytes }
        val hashCandidates = bySize.values.filter { it.size >= 2 }
        val total = hashCandidates.sumOf { it.size }
        var checked = 0

        val groups = ArrayList<DuplicateGroup>()
        for (sameSize in hashCandidates) {
            val byHash = LinkedHashMap<String, MutableList<MediaCandidate>>()
            for (candidate in sameSize) {
                if (isCancelled()) return DuplicateScan(emptyList(), cancelled = true)
                val file = File(candidate.path)
                if (file.isFile && file.length() == candidate.sizeBytes) {
                    val hash = try {
                        fullHash(file)
                    } catch (_: Exception) {
                        null
                    }
                    if (hash != null) byHash.getOrPut(hash) { ArrayList() }.add(candidate)
                }
                checked++
                onProgress(checked, total)
            }
            for ((hash, members) in byHash) {
                if (members.size < 2) continue
                val ordered = members.sortedWith(keeperComparator)
                groups += DuplicateGroup(
                    hash = hash,
                    sizeBytes = ordered.first().sizeBytes,
                    kept = ordered.first(),
                    duplicates = ordered.drop(1),
                )
            }
        }
        groups.sortWith(
            compareByDescending<DuplicateGroup> { it.removedBytes }
                .thenBy { it.kept.path },
        )
        return DuplicateScan(groups)
    }

    companion object {
        /**
         * Oldest known modified time first (unknown 0 sorts last), then the
         * shortest path, then the lexical path and storage identity. This is
         * the rule chosen for v0.5.1 (ADR 0015).
         */
        val keeperComparator: Comparator<MediaCandidate> = compareBy<MediaCandidate>(
            { if (it.dateModifiedSeconds > 0L) it.dateModifiedSeconds else Long.MAX_VALUE },
            { it.path.length },
            { it.path },
            { it.volume },
            { it.id },
        )
    }
}
