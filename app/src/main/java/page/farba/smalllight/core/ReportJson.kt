package page.farba.smalllight.core

/**
 * Deterministic, pretty-printed JSON for [ReportModel]. Pure Kotlin on
 * purpose: no `org.json` stub in JVM unit tests and no dependency, while the
 * field names and order stay identical between app and tests.
 */
object ReportJson {

    fun encode(model: ReportModel): String = render(toJson(model))

    private sealed interface Json {
        data class Obj(val fields: List<Pair<String, Json>>) : Json
        data class Arr(val values: List<Json>) : Json
        data class Str(val value: String) : Json
        data class Num(val value: Long) : Json
        data class Dec(val value: Double) : Json
        data class Bool(val value: Boolean) : Json
        data object Null : Json
    }

    private fun toJson(model: ReportModel): Json = obj(
        "schemaVersion" to num(model.schemaVersion.toLong()),
        "reportId" to str(model.reportId),
        "generatedAt" to str(model.generatedAt),
        "app" to obj(
            "packageName" to str(model.app.packageName),
            "versionName" to str(model.app.versionName),
            "versionCode" to num(model.app.versionCode),
        ),
        "device" to obj(
            "manufacturer" to str(model.device.manufacturer),
            "model" to str(model.device.model),
            "sdkInt" to num(model.device.sdkInt.toLong()),
            "release" to str(model.device.release),
            "abis" to arr(model.device.abis.map(::str)),
        ),
        "access" to obj(
            "storageState" to str(model.access.storageState),
            "allFiles" to bool(model.access.allFiles),
            "legacyRead" to bool(model.access.legacyRead),
            "legacyWrite" to bool(model.access.legacyWrite),
            "notificationsGranted" to bool(model.access.notificationsGranted),
        ),
        "plan" to (model.plan?.let(::planJson) ?: Json.Null),
        "runs" to arr(model.runs.map(::runJson)),
        "selfChecks" to arr(model.selfChecks.map(::selfCheckJson)),
        "exceptions" to arr(model.exceptions.map(::exceptionJson)),
    )

    private fun planJson(plan: PlanReport): Json = obj(
        "mode" to str(plan.mode),
        "scannedCount" to num(plan.scannedCount.toLong()),
        "scannedBytes" to num(plan.scannedBytes),
        "eligibleCount" to num(plan.eligibleCount.toLong()),
        "eligibleSourceBytes" to num(plan.eligibleSourceBytes),
        "estimatedBytesAfter" to num(plan.estimatedBytesAfter),
        "estimatedSavingsBytes" to num(plan.estimatedSavingsBytes),
        "skippedCount" to num(plan.skippedCount.toLong()),
        "pendingCount" to num(plan.pendingCount.toLong()),
        "items" to arr(
            plan.items.map { item ->
                obj(
                    "id" to num(item.id),
                    "path" to str(item.path),
                    "displayName" to str(item.displayName),
                    "kind" to str(item.kind),
                    "sizeBytes" to num(item.sizeBytes),
                    "decision" to str(item.decision),
                    "estimatedBytesAfter" to (item.estimatedBytesAfter?.let(::num) ?: Json.Null),
                    "skipReason" to (item.skipReason?.let(::str) ?: Json.Null),
                )
            },
        ),
    )

    private fun runJson(run: RunReport): Json = obj(
        "id" to str(run.id),
        "kind" to str(run.kind),
        "startedAt" to str(run.startedAt),
        "finishedAt" to (run.finishedAt?.let(::str) ?: Json.Null),
        "mode" to (run.mode?.let(::str) ?: Json.Null),
        "flags" to (run.flags?.let { flags ->
            obj(
                "removeDuplicates" to bool(flags.removeDuplicates),
                "writeDuplicateMap" to bool(flags.writeDuplicateMap),
            )
        } ?: Json.Null),
        "cancelled" to bool(run.cancelled),
        "errorMessage" to (run.errorMessage?.let(::str) ?: Json.Null),
        "totals" to (run.totals?.let { totals ->
            obj(
                "total" to num(totals.total.toLong()),
                "processed" to num(totals.processed.toLong()),
                "compressed" to num(totals.compressed.toLong()),
                "skipped" to num(totals.skipped.toLong()),
                "failed" to num(totals.failed.toLong()),
                "bytesSaved" to num(totals.bytesSaved),
                "duplicatesRemoved" to num(totals.duplicatesRemoved.toLong()),
                "duplicateBytesFreed" to num(totals.duplicateBytesFreed),
                "warnings" to num(totals.warnings.toLong()),
                "enhanced" to num(totals.enhanced.toLong()),
                "outputBytes" to num(totals.outputBytes),
            )
        } ?: Json.Null),
        "events" to arr(
            run.events.map { event ->
                obj(
                    "at" to str(event.at),
                    "kind" to str(event.kind),
                    "message" to (event.message?.let(::str) ?: Json.Null),
                )
            },
        ),
        "files" to arr(run.files.map(::fileJson)),
        "duplicateGroups" to arr(
            run.duplicateGroups.map { group ->
                obj(
                    "hash" to str(group.hash),
                    "sizeBytes" to num(group.sizeBytes),
                    "keptPath" to str(group.keptPath),
                    "duplicatePaths" to arr(group.duplicatePaths.map(::str)),
                )
            },
        ),
        "duplicateMapPath" to (run.duplicateMapPath?.let(::str) ?: Json.Null),
        "bigLightOutputs" to arr(
            run.bigLightOutputs.map { output ->
                obj(
                    "sourceName" to str(output.sourceName),
                    "outputPath" to str(output.outputPath),
                    "sourceBytes" to num(output.sourceBytes),
                    "outputBytes" to num(output.outputBytes),
                )
            },
        ),
        "exceptions" to arr(run.exceptions.map(::exceptionJson)),
    )

    private fun fileJson(file: FileOutcomeReport): Json = obj(
        "path" to str(file.path),
        "displayName" to str(file.displayName),
        "kind" to str(file.kind),
        "outcome" to str(file.outcome),
        "sourceBytes" to num(file.sourceBytes),
        "outputBytes" to (file.outputBytes?.let(::num) ?: Json.Null),
        "estimatedBytesAfter" to (file.estimatedBytesAfter?.let(::num) ?: Json.Null),
        "errorCode" to (file.errorCode?.let(::str) ?: Json.Null),
        "errorMessage" to (file.errorMessage?.let(::str) ?: Json.Null),
        "warning" to (file.warning?.let(::str) ?: Json.Null),
        "verification" to (file.verification?.let(::str) ?: Json.Null),
        "mediaStoreWarning" to (file.mediaStoreWarning?.let(::str) ?: Json.Null),
    )

    private fun selfCheckJson(check: SelfCheckReport): Json = obj(
        "name" to str(check.name),
        "passed" to bool(check.passed),
        "detail" to str(check.detail),
    )

    private fun exceptionJson(exception: ExceptionReport): Json = obj(
        "context" to str(exception.context),
        "message" to str(exception.message),
        "sanitizedTrace" to str(exception.sanitizedTrace),
    )

    private fun obj(vararg fields: Pair<String, Json>): Json = Json.Obj(fields.toList())
    private fun arr(values: List<Json>): Json = Json.Arr(values)
    private fun str(value: String): Json = Json.Str(value)
    private fun num(value: Long): Json = Json.Num(value)
    private fun bool(value: Boolean): Json = Json.Bool(value)

    private fun render(json: Json): String = buildString {
        appendJson(json, 0)
        append('\n')
    }

    private fun StringBuilder.appendJson(json: Json, level: Int) {
        when (json) {
            is Json.Obj -> {
                if (json.fields.isEmpty()) {
                    append("{}")
                    return
                }
                append("{\n")
                json.fields.forEachIndexed { index, (key, value) ->
                    indent(level + 1)
                    appendQuote(key)
                    append(": ")
                    appendJson(value, level + 1)
                    if (index < json.fields.lastIndex) append(',')
                    append('\n')
                }
                indent(level)
                append('}')
            }

            is Json.Arr -> {
                if (json.values.isEmpty()) {
                    append("[]")
                    return
                }
                append("[\n")
                json.values.forEachIndexed { index, value ->
                    indent(level + 1)
                    appendJson(value, level + 1)
                    if (index < json.values.lastIndex) append(',')
                    append('\n')
                }
                indent(level)
                append(']')
            }

            is Json.Str -> appendQuote(json.value)
            is Json.Num -> append(json.value)
            is Json.Dec -> append(json.value)
            is Json.Bool -> append(json.value)
            Json.Null -> append("null")
        }
    }

    private fun StringBuilder.indent(level: Int) {
        repeat(level) { append("  ") }
    }

    private fun StringBuilder.appendQuote(value: String) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }
}
