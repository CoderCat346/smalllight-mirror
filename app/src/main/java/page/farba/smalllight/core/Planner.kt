package page.farba.smalllight.core

/**
 * Turns a scanned library into a plan: what would be compressed, what is
 * skipped and why, and what the totals are. Pure function of its inputs.
 */
class Planner(private val estimator: SavingsEstimator = SavingsEstimator()) {

    fun plan(
        candidates: List<MediaCandidate>,
        policy: Policy,
        excludedPathPrefixes: List<String> = emptyList(),
        handledPaths: Set<String> = emptySet(),
    ): Plan {
        val items = candidates.map { candidate ->
            val excluded = excludedPathPrefixes.any { prefix ->
                prefix.isNotEmpty() && candidate.path.startsWith(prefix)
            }
            val decision = when {
                excluded -> Decision.Skip(SkipReason.Excluded)
                // Already handled under this exact policy with unchanged
                // size and mtime: never offer it again (ADR 0003).
                candidate.path in handledPaths -> Decision.Skip(SkipReason.AlreadyEfficient)
                else -> estimator.estimate(candidate, policy)
            }
            PlannedItem(candidate, decision)
        }
        return Plan(items)
    }
}

data class Plan(val items: List<PlannedItem>) {

    val eligible: List<PlannedItem> = items.filter { it.decision is Decision.Compress }
    val pending: List<PlannedItem> = items.filter { it.decision is Decision.EstimatePending }
    val skipped: List<PlannedItem> = items.filter { it.decision is Decision.Skip }

    val scannedCount: Int get() = items.size
    val scannedBytes: Long = items.sumOf { it.candidate.sizeBytes }
    val eligibleSourceBytes: Long = eligible.sumOf { it.candidate.sizeBytes }
    val estimatedBytesAfter: Long = eligible.sumOf {
        (it.decision as Decision.Compress).estimatedBytesAfter
    }
    val estimatedSavingsBytes: Long get() = (eligibleSourceBytes - estimatedBytesAfter).coerceAtLeast(0L)

    fun eligibleCountOf(kind: MediaKind): Int = eligible.count { it.candidate.kind == kind }
    fun pendingCountOf(kind: MediaKind): Int = pending.count { it.candidate.kind == kind }
    fun scannedCountOf(kind: MediaKind): Int = items.count { it.candidate.kind == kind }

    /**
     * The order an actual run should use: images first (cheap, quick progress),
     * then PDFs, videos last because they generate the heat. Smallest first
     * within a kind.
     */
    fun executionOrder(): List<PlannedItem> = eligible.sortedWith(
        compareBy<PlannedItem> { it.candidate.kind.executionRank }
            .thenBy { it.candidate.sizeBytes }
            .thenBy { it.candidate.id },
    )

    /** Biggest predicted wins first, for the preview list. */
    fun topSavings(limit: Int): List<PlannedItem> = eligible
        .sortedWith(
            compareByDescending<PlannedItem> { it.estimatedSavingsBytes }
                .thenBy { it.candidate.displayName },
        )
        .take(limit)
}
