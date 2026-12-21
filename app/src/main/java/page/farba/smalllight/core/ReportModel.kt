package page.farba.smalllight.core

/**
 * Canonical diagnostics report model (ADR 0016). One instance is serialized
 * both to JSON (`docs/diagnostics.md`) and to Markdown so the two exports can
 * never disagree. Pure Kotlin so JVM tests can build, encode and validate it.
 */
data class ReportModel(
    val schemaVersion: Int = SCHEMA_VERSION,
    val reportId: String,
    val generatedAt: String,
    val app: AppReport,
    val device: DeviceReport,
    val access: AccessReport,
    val plan: PlanReport? = null,
    val runs: List<RunReport> = emptyList(),
    val selfChecks: List<SelfCheckReport> = emptyList(),
    val exceptions: List<ExceptionReport> = emptyList(),
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

data class AppReport(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
)

data class DeviceReport(
    val manufacturer: String,
    val model: String,
    val sdkInt: Int,
    val release: String,
    val abis: List<String>,
)

data class AccessReport(
    val storageState: String,
    val allFiles: Boolean,
    val legacyRead: Boolean,
    val legacyWrite: Boolean,
    val notificationsGranted: Boolean,
)

data class PlanReport(
    val mode: String,
    val scannedCount: Int,
    val scannedBytes: Long,
    val eligibleCount: Int,
    val eligibleSourceBytes: Long,
    val estimatedBytesAfter: Long,
    val estimatedSavingsBytes: Long,
    val skippedCount: Int,
    val pendingCount: Int,
    val items: List<PlanItemReport>,
)

data class PlanItemReport(
    val id: Long,
    val path: String,
    val displayName: String,
    val kind: String,
    val sizeBytes: Long,
    val decision: String,
    val estimatedBytesAfter: Long? = null,
    val skipReason: String? = null,
)

/** A compression or Big Light run captured for a diagnostics report. */
data class RunReport(
    val id: String,
    val kind: String,
    val startedAt: String,
    val finishedAt: String? = null,
    val mode: String? = null,
    val flags: RunFlagsReport? = null,
    val cancelled: Boolean = false,
    val errorMessage: String? = null,
    val totals: RunTotalsReport? = null,
    val events: List<RunEventReport> = emptyList(),
    val files: List<FileOutcomeReport> = emptyList(),
    val duplicateGroups: List<DuplicateGroupReport> = emptyList(),
    val duplicateMapPath: String? = null,
    val bigLightOutputs: List<BigLightOutputReport> = emptyList(),
    val exceptions: List<ExceptionReport> = emptyList(),
)

data class RunFlagsReport(
    val removeDuplicates: Boolean,
    val writeDuplicateMap: Boolean,
)

data class RunTotalsReport(
    val total: Int,
    val processed: Int,
    val compressed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val bytesSaved: Long = 0L,
    val duplicatesRemoved: Int = 0,
    val duplicateBytesFreed: Long = 0L,
    val warnings: Int = 0,
    val enhanced: Int = 0,
    val outputBytes: Long = 0L,
)

data class RunEventReport(
    val at: String,
    val kind: String,
    val message: String? = null,
)

data class FileOutcomeReport(
    val path: String,
    val displayName: String,
    val kind: String,
    val outcome: String,
    val sourceBytes: Long,
    val outputBytes: Long? = null,
    val estimatedBytesAfter: Long? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val warning: String? = null,
    val verification: String? = null,
    val mediaStoreWarning: String? = null,
)

data class DuplicateGroupReport(
    val hash: String,
    val sizeBytes: Long,
    val keptPath: String,
    val duplicatePaths: List<String>,
)

data class BigLightOutputReport(
    val sourceName: String,
    val outputPath: String,
    val sourceBytes: Long,
    val outputBytes: Long,
)

data class SelfCheckReport(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

data class ExceptionReport(
    val context: String,
    val message: String,
    val sanitizedTrace: String,
)

/** Pure conversion of the preview plan into the report's plan snapshot. */
fun Plan.toReport(mode: CompressionMode): PlanReport = PlanReport(
    mode = mode.name,
    scannedCount = scannedCount,
    scannedBytes = scannedBytes,
    eligibleCount = eligible.size,
    eligibleSourceBytes = eligibleSourceBytes,
    estimatedBytesAfter = estimatedBytesAfter,
    estimatedSavingsBytes = estimatedSavingsBytes,
    skippedCount = skipped.size,
    pendingCount = pending.size,
    items = items.map { item ->
        val decision = item.decision
        PlanItemReport(
            id = item.candidate.id,
            path = item.candidate.path,
            displayName = item.candidate.displayName,
            kind = item.candidate.kind.name,
            sizeBytes = item.candidate.sizeBytes,
            decision = when (decision) {
                is Decision.Compress -> "compress"
                is Decision.Skip -> "skip"
                Decision.EstimatePending -> "pending"
            },
            estimatedBytesAfter = (decision as? Decision.Compress)?.estimatedBytesAfter,
            skipReason = (decision as? Decision.Skip)?.reason?.name,
        )
    },
)

/**
 * Strips user filesystem paths from exception messages and stack traces before
 * they enter a report; class names, line numbers and causes stay useful.
 */
object ReportSanitizer {
    private val absolutePath = Regex(
        """/(?:storage|sdcard|mnt|data|system|proc|tmp|var|home|root)(?:/[^\s"'():;]+)+""",
    )
    private const val MAX_TRACE_LINES = 60

    fun text(value: String): String = absolutePath.replace(value, "<path>")

    fun fromThrowable(context: String, throwable: Throwable): ExceptionReport {
        val trace = throwable.stackTraceToString()
            .lineSequence()
            .take(MAX_TRACE_LINES)
            .joinToString("\n")
        return ExceptionReport(
            context = context,
            message = text(throwable.message ?: throwable.javaClass.simpleName),
            sanitizedTrace = text(trace),
        )
    }
}
