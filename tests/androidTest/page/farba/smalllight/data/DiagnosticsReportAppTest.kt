package page.farba.smalllight.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import page.farba.smalllight.DeviceTestSupport
import page.farba.smalllight.TestFixtures
import java.io.File
import java.io.IOException

/**
 * Diagnostics reports end to end on a device with real shared Documents
 * storage: the pair is written under Documents/Small Light/reports, parses as
 * schema 1 and never includes raw absolute paths in exceptions (ADR 0016).
 */
@RunWith(AndroidJUnit4::class)
class DiagnosticsReportAppTest {

    private lateinit var context: Context
    private lateinit var workspace: File
    private val generatedFiles = ArrayList<File>()

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("diagnostics")
        DeviceTestSupport.requireStorageAccess(context)
    }

    @After
    fun tearDown() {
        generatedFiles.forEach { it.delete() }
        generatedFiles.clear()
        TestFixtures.deleteRecursively(workspace)
    }

    @Test
    fun generatedReportPairAppearsUnderDocumentsParsesAndIsSanitised() = runBlocking {
        val rawPath = "/storage/emulated/0/DCIM/secret-photo.jpg"
        DiagnosticsRecorder.recordTopException(
            "diagnostics_app_test",
            IOException("Could not read $rawPath: permission denied"),
        )

        val result = DiagnosticsReporter(context).generate()

        assertTrue("Expected Success but was $result", result is DiagnosticsReporter.GenerateResult.Success)
        result as DiagnosticsReporter.GenerateResult.Success
        val jsonFile = File(result.jsonPath)
        val markdownFile = File(result.markdownPath)
        generatedFiles += jsonFile
        generatedFiles += markdownFile

        val reportsDir = File(LocalFiles.documentsRoot(), "reports")
        assertEquals(reportsDir.absolutePath, jsonFile.parentFile?.absolutePath)
        assertEquals(reportsDir.absolutePath, markdownFile.parentFile?.absolutePath)
        assertTrue(jsonFile.name.startsWith("smalllight-report-"))
        assertTrue(jsonFile.name.endsWith(".json"))
        assertEquals(jsonFile.name.removeSuffix(".json") + ".md", markdownFile.name)
        assertTrue(jsonFile.isFile && jsonFile.length() > 0L)
        assertTrue(markdownFile.isFile && markdownFile.length() > 0L)

        val jsonText = jsonFile.readText()
        val markdown = markdownFile.readText()
        val root = JSONObject(jsonText)
        assertEquals(1, root.getInt("schemaVersion"))
        assertEquals(result.model.reportId, root.getString("reportId"))
        assertEquals("page.farba.smalllight", root.getJSONObject("app").getString("packageName"))
        assertEquals(
            jsonFile.name.removePrefix("smalllight-report-").removeSuffix(".json"),
            result.model.reportId,
        )
        assertTrue(markdown.contains(result.model.reportId))
        assertTrue(markdown.contains("# Small Light diagnostics report"))

        val exceptions = root.getJSONArray("exceptions")
        var found = false
        for (index in 0 until exceptions.length()) {
            val entry = exceptions.getJSONObject(index)
            if (entry.getString("context") != "diagnostics_app_test") continue
            found = true
            val message = entry.getString("message")
            val trace = entry.getString("sanitizedTrace")
            assertTrue("Exception message should be sanitised, was: $message", message.contains("<path>"))
            assertFalse("Raw path leaked into message: $message", message.contains(rawPath))
            assertFalse("Raw path leaked into trace: $trace", trace.contains(rawPath))
        }
        assertTrue("Recorded exception must be present in the report", found)
        assertFalse("Raw path leaked into JSON", jsonText.contains(rawPath))
        assertFalse("Raw path leaked into Markdown", markdown.contains(rawPath))
        assertFalse(
            "Absolute storage path must not appear in exceptions of the report",
            jsonText.contains("/storage/emulated/0/DCIM/secret-photo.jpg"),
        )
    }

    @Test
    fun selfChecksAllPassWithStorageAccessAndIntegerVersion() = runBlocking {
        val checks = DiagnosticsReporter(context).runSelfChecks()
        val byName = checks.associateBy { it.name }
        assertTrue("storage_access expected: $checks", byName["storage_access"]?.passed == true)
        assertTrue("planner_savings_sanity expected: $checks", byName["planner_savings_sanity"]?.passed == true)
        assertTrue("bundled_big_light_model expected: $checks", byName["bundled_big_light_model"]?.passed == true)
        assertTrue("output_folder_writable expected: $checks", byName["output_folder_writable"]?.passed == true)
        assertTrue("no_internet_permission expected: $checks", byName["no_internet_permission"]?.passed == true)
        assertTrue(
            "Model check should report the 199952 byte size, was ${byName["bundled_big_light_model"]?.detail}",
            byName["bundled_big_light_model"]?.detail?.contains("199952") == true,
        )
    }
}
