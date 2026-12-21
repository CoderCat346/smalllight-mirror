package page.farba.smalllight.data

import page.farba.smalllight.core.BigLightOutputReport
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.DuplicateGroupReport
import page.farba.smalllight.core.ExceptionReport
import page.farba.smalllight.core.FileOutcomeReport
import page.farba.smalllight.core.Plan
import page.farba.smalllight.core.PlanReport
import page.farba.smalllight.core.ReportSanitizer
import page.farba.smalllight.core.RunEventReport
import page.farba.smalllight.core.RunFlagsReport
import page.farba.smalllight.core.RunReport
import page.farba.smalllight.core.RunTotalsReport
import page.farba.smalllight.core.SelfCheckReport
import page.farba.smalllight.core.toReport

/**
 * Process-local research log feeding [DiagnosticsReporter] (ADR 0016). Runs
 * append structured facts as they happen; nothing here touches the network,
 * and nothing is written to disk until a report is generated or auto-saved.
 */
object DiagnosticsRecorder {

    data class Snapshot(
        val plan: PlanReport?,
        val runs: List<RunReport>,
        val selfChecks: List<SelfCheckReport>,
        val exceptions: List<ExceptionReport>,
    )

    private val lock = Any()
    private var plan: PlanReport? = null
    private val runs = ArrayList<RunReport>()
    private val active = HashMap<String, Int>()
    private var selfChecks: List<SelfCheckReport> = emptyList()
    private val exceptions = ArrayList<ExceptionReport>()
    private var nextId = 0L

    fun recordPlan(plan: Plan, mode: CompressionMode) {
        synchronized(lock) { this.plan = plan.toReport(mode) }
    }

    fun startRun(
        kind: String,
        mode: CompressionMode? = null,
        flags: RunFlagsReport? = null,
    ): String = synchronized(lock) {
        val now = System.currentTimeMillis()
        val id = "$kind-${LocalFiles.timestamp(now)}-${nextId++}"
        active[id] = runs.size
        runs += RunReport(
            id = id,
            kind = kind,
            startedAt = LocalFiles.isoNow(now),
            mode = mode?.name,
            flags = flags,
        )
        id
    }

    private fun update(runId: String, change: (RunReport) -> RunReport) {
        synchronized(lock) {
            val index = active[runId] ?: return
            runs[index] = change(runs[index])
        }
    }

    fun addEvent(runId: String, kind: String, message: String? = null) {
        update(runId) {
            it.copy(events = it.events + RunEventReport(LocalFiles.isoNow(), kind, message))
        }
    }

    fun recordFile(runId: String, file: FileOutcomeReport) {
        update(runId) { it.copy(files = it.files + file) }
    }

    fun recordDuplicateGroup(runId: String, group: DuplicateGroupReport) {
        update(runId) { it.copy(duplicateGroups = it.duplicateGroups + group) }
    }

    fun setDuplicateMapPath(runId: String, path: String) {
        update(runId) { it.copy(duplicateMapPath = path) }
    }

    fun recordBigLightOutput(runId: String, output: BigLightOutputReport) {
        update(runId) { it.copy(bigLightOutputs = it.bigLightOutputs + output) }
    }

    fun recordRunException(runId: String, context: String, throwable: Throwable) {
        val report = ReportSanitizer.fromThrowable(context, throwable)
        update(runId) { it.copy(exceptions = it.exceptions + report) }
        synchronized(lock) { exceptions += report }
    }

    fun recordTopException(context: String, throwable: Throwable) {
        val report = ReportSanitizer.fromThrowable(context, throwable)
        synchronized(lock) { exceptions += report }
    }

    fun finishRun(
        runId: String,
        totals: RunTotalsReport,
        cancelled: Boolean,
        errorMessage: String? = null,
    ) {
        update(runId) {
            it.copy(
                finishedAt = LocalFiles.isoNow(),
                totals = totals,
                cancelled = cancelled,
                errorMessage = errorMessage,
            )
        }
        synchronized(lock) { active.remove(runId) }
    }

    fun recordSelfChecks(checks: List<SelfCheckReport>) {
        synchronized(lock) { selfChecks = checks.toList() }
    }

    fun snapshot(): Snapshot = synchronized(lock) {
        Snapshot(
            plan = plan,
            runs = runs.toList(),
            selfChecks = selfChecks,
            exceptions = exceptions.toList(),
        )
    }
}
