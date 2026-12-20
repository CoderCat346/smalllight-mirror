package page.farba.smalllight.core

enum class MediaKind {
    Image,
    Video,
    Pdf;

    /** Execution order rank: cheap, cool work first; video (heat) last. */
    val executionRank: Int
        get() = when (this) {
            Image -> 0
            Pdf -> 1
            Video -> 2
        }
}

/**
 * One file as MediaStore describes it. Pure data so the planner and estimator
 * stay testable without a device.
 */
data class MediaCandidate(
    val id: Long,
    val path: String,
    val displayName: String,
    val sizeBytes: Long,
    val kind: MediaKind,
    val mimeType: String,
    val dateModifiedSeconds: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    /** MediaStore volume name (`external` for shared storage, a UUID for an SD card). */
    val volume: String = VOLUME_EXTERNAL,
) {
    /** Row id is only unique within a volume, so keys combine both. */
    val storageKey: String get() = "$volume:$id"

    companion object {
        const val VOLUME_EXTERNAL = "external"
    }
}

enum class SkipReason {
    TooSmall,
    AlreadyEfficient,
    UnsupportedFormat,
    UnknownDimensions,
    UnknownDuration,
    Excluded,
}

sealed interface Decision {
    /** Worth compressing; [estimatedBytesAfter] is the predicted output size. */
    data class Compress(val estimatedBytesAfter: Long) : Decision
    data class Skip(val reason: SkipReason) : Decision

    /**
     * Eligible in principle, but we cannot estimate it yet (PDFs until the PDF
     * engine lands, ADR 0006). Shown to the user as pending, never as savings.
     */
    data object EstimatePending : Decision
}

data class PlannedItem(
    val candidate: MediaCandidate,
    val decision: Decision,
) {
    val estimatedSavingsBytes: Long
        get() = when (decision) {
            is Decision.Compress -> (candidate.sizeBytes - decision.estimatedBytesAfter).coerceAtLeast(0)
            else -> 0
        }
}
