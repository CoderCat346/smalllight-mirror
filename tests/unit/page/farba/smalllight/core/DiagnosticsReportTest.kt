package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * Keeps the exported diagnostics schema honest: committed JSON fixtures are
 * read back, their totals are checked against the files they describe, and the
 * plan fixture is replayed through the real planner (ADR 0016).
 */
class DiagnosticsReportTest {

    private fun fixture(name: String): String {
        val paths = listOf(
            File("tests/fixtures/diagnostics/$name"),
            File("../tests/fixtures/diagnostics/$name"),
        )
        return paths.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("Missing fixture $name; looked in ${paths.map { it.absolutePath }}")
    }

    private fun candidate(json: Map<String, Any?>): MediaCandidate = MediaCandidate(
        id = MiniJson.num(json["id"]),
        path = MiniJson.str(json["path"]),
        displayName = MiniJson.str(json["displayName"]),
        sizeBytes = MiniJson.num(json["sizeBytes"]),
        kind = MediaKind.valueOf(MiniJson.str(json["kind"])),
        mimeType = MiniJson.str(json["mimeType"]),
        dateModifiedSeconds = MiniJson.num(json["dateModifiedSeconds"]),
        width = MiniJson.num(json["width"]).toInt(),
        height = MiniJson.num(json["height"]).toInt(),
        durationMs = MiniJson.num(json["durationMs"]),
        volume = MiniJson.str(json["volume"]),
    )

    @Test
    fun `plan fixture replays through the planner and matches its totals`() {
        val root = MiniJson.obj(MiniJson.parse(fixture("plan-space-saver.json")))
        val mode = CompressionMode.valueOf(MiniJson.str(root["mode"]))
        val sdkInt = MiniJson.num(root["sdkInt"]).toInt()
        val candidates = MiniJson.arr(root["candidates"]).map { candidate(MiniJson.obj(it)) }
        val expected = MiniJson.obj(root["expected"])

        val report = Planner()
            .plan(candidates, Policy.forMode(mode, sdkInt))
            .toReport(mode)

        assertEquals(MiniJson.num(expected["scannedCount"]).toInt(), report.scannedCount)
        assertEquals(MiniJson.num(expected["scannedBytes"]), report.scannedBytes)
        assertEquals(MiniJson.num(expected["eligibleCount"]).toInt(), report.eligibleCount)
        assertEquals(MiniJson.num(expected["eligibleSourceBytes"]), report.eligibleSourceBytes)
        assertEquals(MiniJson.num(expected["estimatedBytesAfter"]), report.estimatedBytesAfter)
        assertEquals(MiniJson.num(expected["estimatedSavingsBytes"]), report.estimatedSavingsBytes)
        assertEquals(MiniJson.num(expected["skippedCount"]).toInt(), report.skippedCount)
        assertEquals(MiniJson.num(expected["pendingCount"]).toInt(), report.pendingCount)

        val expectedItems = MiniJson.arr(expected["items"]).map { MiniJson.obj(it) }
        assertEquals(expectedItems.size, report.items.size)
        expectedItems.forEachIndexed { index, item ->
            val actual = report.items[index]
            assertEquals(MiniJson.num(item["id"]), actual.id)
            assertEquals(MiniJson.str(item["decision"]), actual.decision)
            assertEquals(
                (item["estimatedBytesAfter"] as? Number)?.toLong(),
                actual.estimatedBytesAfter,
            )
            assertEquals(item["skipReason"], actual.skipReason)
        }
        assertEquals(
            report.eligibleSourceBytes - report.estimatedBytesAfter,
            report.estimatedSavingsBytes,
        )
    }

    @Test
    fun `sample report fixture has a coherent schema and totals`() {
        val root = MiniJson.obj(MiniJson.parse(fixture("sample-report.json")))

        assertEquals(ReportModel.SCHEMA_VERSION.toLong(), MiniJson.num(root["schemaVersion"]))
        assertEquals("page.farba.smalllight", MiniJson.str(MiniJson.obj(root["app"])["packageName"]))
        assertNotNull(MiniJson.str(root["reportId"]))
        assertNotNull(MiniJson.str(root["generatedAt"]))
        assertTrue(MiniJson.arr(MiniJson.obj(root["device"])["abis"]).isNotEmpty())
        MiniJson.bool(MiniJson.obj(root["access"])["allFiles"])

        val plan = MiniJson.obj(root["plan"])
        val items = MiniJson.arr(plan["items"])
        assertEquals(MiniJson.num(plan["scannedCount"]).toInt(), items.size)
        assertEquals(MiniJson.num(plan["eligibleCount"]).toInt(), items.count {
            MiniJson.str(MiniJson.obj(it)["decision"]) == "compress"
        })
        assertEquals(MiniJson.num(plan["skippedCount"]).toInt(), items.count {
            MiniJson.str(MiniJson.obj(it)["decision"]) == "skip"
        })
        assertEquals(
            items.sumOf { MiniJson.num(MiniJson.obj(it)["sizeBytes"]) },
            MiniJson.num(plan["scannedBytes"]),
        )
        assertEquals(
            MiniJson.num(plan["eligibleSourceBytes"]) - MiniJson.num(plan["estimatedBytesAfter"]),
            MiniJson.num(plan["estimatedSavingsBytes"]),
        )

        val run = MiniJson.obj(MiniJson.arr(root["runs"]).single())
        val files = MiniJson.arr(run["files"]).map { MiniJson.obj(it) }
        val totals = MiniJson.obj(run["totals"])
        assertEquals(files.size, MiniJson.num(totals["total"]).toInt())
        assertEquals(files.size, MiniJson.num(totals["processed"]).toInt())
        assertEquals(files.count { MiniJson.str(it["outcome"]) == "compressed" }, MiniJson.num(totals["compressed"]).toInt())
        assertEquals(files.count { MiniJson.str(it["outcome"]) == "skipped" }, MiniJson.num(totals["skipped"]).toInt())
        assertEquals(files.count { MiniJson.str(it["outcome"]) == "failed" }, MiniJson.num(totals["failed"]).toInt())
        assertEquals(
            files.sumOf { (it["outputBytes"] as? Number)?.toLong() ?: 0L },
            MiniJson.num(totals["outputBytes"]),
        )

        val group = MiniJson.obj(MiniJson.arr(run["duplicateGroups"]).single())
        val duplicatePaths = MiniJson.arr(group["duplicatePaths"])
        assertEquals(duplicatePaths.size.toLong(), MiniJson.num(totals["duplicatesRemoved"]))
        assertEquals(
            duplicatePaths.size * MiniJson.num(group["sizeBytes"]),
            MiniJson.num(totals["duplicateBytesFreed"]),
        )
        assertTrue(MiniJson.str(run["duplicateMapPath"]).contains("duplicate-map-"))

        assertTrue(MiniJson.arr(root["selfChecks"]).all { MiniJson.bool(MiniJson.obj(it)["passed"]) })
        assertTrue(MiniJson.arr(root["exceptions"]).isNotEmpty())
        assertFalse(MiniJson.str(MiniJson.obj(MiniJson.arr(root["exceptions"]).single())["message"]).contains("/storage"))
    }

    @Test
    fun `json encoder writes every documented top-level field and parses back`() {
        val model = ReportModel(
            reportId = "20261221-143005",
            generatedAt = "2026-12-21T14:30:05+05:30",
            app = AppReport("page.farba.smalllight", "0.5.1", 6),
            device = DeviceReport("Google", "Pixel 8", 35, "15", listOf("arm64-v8a")),
            access = AccessReport("AllFiles", true, true, true, true),
        )

        val parsed = MiniJson.obj(MiniJson.parse(ReportJson.encode(model)))

        assertEquals(
            listOf(
                "schemaVersion",
                "reportId",
                "generatedAt",
                "app",
                "device",
                "access",
                "plan",
                "runs",
                "selfChecks",
                "exceptions",
            ),
            parsed.keys.toList(),
        )
        assertEquals(ReportModel.SCHEMA_VERSION.toLong(), MiniJson.num(parsed["schemaVersion"]))
        assertEquals("20261221-143005", MiniJson.str(parsed["reportId"]))
        assertEquals(null, parsed["plan"])
        assertTrue(MiniJson.arr(parsed["runs"]).isEmpty())
    }

    @Test
    fun `json encoder round-trips quotes backslashes and newlines in paths`() {
        val trickyPath = "/storage/emulated/0/DCIM/a \"quoted\"\\name\nnext.jpg"
        val model = ReportModel(
            reportId = "tricky",
            generatedAt = "now",
            app = AppReport("page.farba.smalllight", "0.5.1", 6),
            device = DeviceReport("Google", "Pixel 8", 35, "15", listOf("arm64-v8a")),
            access = AccessReport("AllFiles", true, true, true, true),
            plan = PlanReport(
                mode = "SpaceSaver",
                scannedCount = 1,
                scannedBytes = 1024,
                eligibleCount = 0,
                eligibleSourceBytes = 0,
                estimatedBytesAfter = 0,
                estimatedSavingsBytes = 0,
                skippedCount = 1,
                pendingCount = 0,
                items = listOf(
                    PlanItemReport(
                        id = 1,
                        path = trickyPath,
                        displayName = "next.jpg",
                        kind = "Image",
                        sizeBytes = 1024,
                        decision = "skip",
                        skipReason = "TooSmall",
                    ),
                ),
            ),
        )

        val encoded = ReportJson.encode(model)
        assertTrue(encoded.contains("\\\"quoted\\\""))

        val parsed = MiniJson.obj(MiniJson.parse(encoded))
        val item = MiniJson.obj(MiniJson.arr(MiniJson.obj(parsed["plan"])["items"]).single())
        assertEquals(trickyPath, MiniJson.str(item["path"]))
    }

    @Test
    fun `markdown renders the same duplicate and run facts as the model`() {
        val model = ReportModel(
            reportId = "20261221-143005",
            generatedAt = "2026-12-21T14:30:05+05:30",
            app = AppReport("page.farba.smalllight", "0.5.1", 6),
            device = DeviceReport("Google", "Pixel 8", 35, "15", listOf("arm64-v8a")),
            access = AccessReport("AllFiles", true, true, true, true),
            runs = listOf(
                RunReport(
                    id = "compression-20261221-143010-0",
                    kind = "compression",
                    startedAt = "2026-12-21T14:30:10+05:30",
                    finishedAt = "2026-12-21T14:32:00+05:30",
                    totals = RunTotalsReport(
                        total = 2,
                        processed = 2,
                        compressed = 1,
                        duplicatesRemoved = 1,
                        duplicateBytesFreed = 524288,
                        bytesSaved = 1000,
                    ),
                    duplicateGroups = listOf(
                        DuplicateGroupReport(
                            hash = "524288:abc",
                            sizeBytes = 524288,
                            keptPath = "/storage/emulated/0/DCIM/photo.jpg",
                            duplicatePaths = listOf("/storage/emulated/0/Pictures/copy.jpg"),
                        ),
                    ),
                    duplicateMapPath = "/storage/emulated/0/Documents/Small Light/duplicate-map-20261221-143010.txt",
                ),
            ),
        )

        val markdown = ReportMarkdown.render(model)

        assertTrue(markdown.startsWith("# Small Light diagnostics report"))
        assertTrue(markdown.contains("duplicatesRemoved=1"))
        assertTrue(markdown.contains("duplicateBytesFreed=524288"))
        assertTrue(markdown.contains("Duplicate map: /storage/emulated/0/Documents/Small Light/duplicate-map-20261221-143010.txt"))
        assertTrue(markdown.contains("kept `/storage/emulated/0/DCIM/photo.jpg`"))
        assertTrue(markdown.contains("`/storage/emulated/0/Pictures/copy.jpg`"))
    }

    @Test
    fun `exception sanitizer removes user paths but keeps the cause and class`() {
        val report = ReportSanitizer.fromThrowable(
            context = "compression_run",
            throwable = IOException("Could not read /storage/emulated/0/DCIM/private photo.jpg"),
        )

        assertEquals("compression_run", report.context)
        assertTrue(report.message.contains("<path>"))
        assertFalse(report.message.contains("/storage"))
        assertTrue(report.sanitizedTrace.contains("java.io.IOException"))
        assertTrue(report.sanitizedTrace.contains("DiagnosticsReportTest"))
    }
}
