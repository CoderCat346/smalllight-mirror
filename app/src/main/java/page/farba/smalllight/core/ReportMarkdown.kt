package page.farba.smalllight.core

/** Human-readable view of the same [ReportModel] that JSON serializes. */
object ReportMarkdown {

    fun render(model: ReportModel): String = buildString {
        appendLine("# Small Light diagnostics report")
        appendLine()
        appendLine("- Report: `${model.reportId}`")
        appendLine("- Generated: ${model.generatedAt}")
        appendLine("- Schema version: ${model.schemaVersion}")
        appendLine()

        appendLine("## App")
        appendLine("- Package: `${model.app.packageName}`")
        appendLine("- Version: ${model.app.versionName} (${model.app.versionCode})")
        appendLine()

        appendLine("## Device")
        appendLine("- Manufacturer: ${model.device.manufacturer}")
        appendLine("- Model: ${model.device.model}")
        appendLine("- Android: ${model.device.release} (API ${model.device.sdkInt})")
        appendLine("- ABIs: ${model.device.abis.joinToString(", ").ifEmpty { "unknown" }}")
        appendLine()

        appendLine("## Storage access")
        appendLine("- State: ${model.access.storageState}")
        appendLine("- All-files: ${yesNo(model.access.allFiles)}")
        appendLine("- Legacy read: ${yesNo(model.access.legacyRead)}")
        appendLine("- Legacy write: ${yesNo(model.access.legacyWrite)}")
        appendLine("- Notifications granted: ${yesNo(model.access.notificationsGranted)}")
        appendLine()

        val plan = model.plan
        appendLine("## Plan snapshot")
        if (plan == null) {
            appendLine("No plan snapshot recorded in this session.")
        } else {
            appendLine("- Mode: ${plan.mode}")
            appendLine("- Scanned: ${plan.scannedCount} files, ${plan.scannedBytes} bytes")
            appendLine(
                "- Eligible: ${plan.eligibleCount} files, ${plan.eligibleSourceBytes} bytes, " +
                    "estimated after ${plan.estimatedBytesAfter} bytes " +
                    "(saves ${plan.estimatedSavingsBytes} bytes)",
            )
            appendLine("- Skipped: ${plan.skippedCount}; pending: ${plan.pendingCount}")
            if (plan.items.isNotEmpty()) {
                appendLine()
                appendLine("| Kind | File | Size | Decision | Detail |")
                appendLine("| --- | --- | ---: | --- | --- |")
                for (item in plan.items) {
                    val detail = when {
                        item.estimatedBytesAfter != null -> "after ${item.estimatedBytesAfter} bytes"
                        item.skipReason != null -> item.skipReason
                        else -> ""
                    }
                    appendLine(
                        "| ${cell(item.kind)} | ${cell(item.path)} | ${item.sizeBytes} | " +
                            "${cell(item.decision)} | ${cell(detail)} |",
                    )
                }
            }
        }
        appendLine()

        appendLine("## Runs")
        if (model.runs.isEmpty()) {
            appendLine("No runs recorded in this session.")
            appendLine()
        } else {
            model.runs.forEach { run ->
                appendLine("### ${run.kind} run `${run.id}`")
                appendLine("- Started: ${run.startedAt}; finished: ${run.finishedAt ?: "running"}")
                appendLine("- Mode: ${run.mode ?: "n/a"}")
                run.flags?.let {
                    appendLine(
                        "- Flags: removeDuplicates=${it.removeDuplicates}, " +
                            "writeDuplicateMap=${it.writeDuplicateMap}",
                    )
                }
                appendLine("- Cancelled: ${yesNo(run.cancelled)}")
                run.errorMessage?.let { appendLine("- Error: $it") }
                run.totals?.let { totals ->
                    appendLine(
                        "- Totals: total=${totals.total}, processed=${totals.processed}, " +
                            "compressed=${totals.compressed}, skipped=${totals.skipped}, " +
                            "failed=${totals.failed}, bytesSaved=${totals.bytesSaved}, " +
                            "duplicatesRemoved=${totals.duplicatesRemoved}, " +
                            "duplicateBytesFreed=${totals.duplicateBytesFreed}, " +
                            "warnings=${totals.warnings}, enhanced=${totals.enhanced}, " +
                            "outputBytes=${totals.outputBytes}",
                    )
                }
                run.duplicateMapPath?.let { appendLine("- Duplicate map: $it") }

                if (run.events.isNotEmpty()) {
                    appendLine()
                    appendLine("Events:")
                    for (event in run.events) {
                        val message = event.message?.let { " — $it" } ?: ""
                        appendLine("- ${event.at} `${event.kind}`$message")
                    }
                }

                if (run.files.isNotEmpty()) {
                    appendLine()
                    appendLine("Files:")
                    for (file in run.files) {
                        val details = buildList {
                            add("size=${file.sourceBytes}")
                            file.outputBytes?.let { add("output=$it") }
                            file.estimatedBytesAfter?.let { add("estimated=$it") }
                            file.verification?.let { add("verification=$it") }
                            file.warning?.let { add("warning=$it") }
                            file.mediaStoreWarning?.let { add("mediaStoreWarning=$it") }
                            file.errorCode?.let { add("code=$it") }
                            file.errorMessage?.let { add("error=$it") }
                        }.joinToString(", ")
                        appendLine(
                            "- `${file.outcome}` ${file.kind} `${file.path}` ($details)",
                        )
                    }
                }

                if (run.duplicateGroups.isNotEmpty()) {
                    appendLine()
                    appendLine("Duplicate groups:")
                    for (group in run.duplicateGroups) {
                        appendLine(
                            "- kept `${group.keptPath}` (${group.sizeBytes} bytes, " +
                                "hash `${group.hash}`): ${group.duplicatePaths.size} copies " +
                                group.duplicatePaths.joinToString("; ") { "`$it`" },
                        )
                    }
                }

                if (run.bigLightOutputs.isNotEmpty()) {
                    appendLine()
                    appendLine("Big Light outputs:")
                    for (output in run.bigLightOutputs) {
                        appendLine(
                            "- `${output.sourceName}` → `${output.outputPath}` " +
                                "(${output.sourceBytes} → ${output.outputBytes} bytes)",
                        )
                    }
                }

                if (run.exceptions.isNotEmpty()) {
                    appendLine()
                    appendLine("Run exceptions:")
                    for (exception in run.exceptions) {
                        appendLine("#### ${exception.context}")
                        appendLine("- Message: ${exception.message}")
                        appendLine("```")
                        appendLine(exception.sanitizedTrace)
                        appendLine("```")
                    }
                }
                appendLine()
            }
        }

        appendLine("## Self-checks")
        if (model.selfChecks.isEmpty()) {
            appendLine("No self-checks recorded.")
        } else {
            for (check in model.selfChecks) {
                appendLine("- ${if (check.passed) "PASS" else "FAIL"} `${check.name}`: ${check.detail}")
            }
        }
        appendLine()

        appendLine("## Exceptions")
        if (model.exceptions.isEmpty()) {
            appendLine("No exceptions recorded.")
        } else {
            for (exception in model.exceptions) {
                appendLine("### ${exception.context}")
                appendLine("- Message: ${exception.message}")
                appendLine("```")
                appendLine(exception.sanitizedTrace)
                appendLine("```")
            }
        }
    }

    private fun yesNo(value: Boolean): String = if (value) "yes" else "no"

    private fun cell(value: String): String = value
        .replace("|", "\\|")
        .replace("\n", " ")
        .replace("\r", " ")
}
