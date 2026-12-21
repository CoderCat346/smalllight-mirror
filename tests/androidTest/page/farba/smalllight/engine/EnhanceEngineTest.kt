package page.farba.smalllight.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import page.farba.smalllight.TestFixtures
import java.io.File
import java.io.FileOutputStream

/**
 * Big Light end to end on a real model asset: a degraded JPEG becomes a new
 * enhanced JPEG next to Pictures/Small Light, the source is only read, and a
 * second run avoids overwriting by using `-2`.
 */
@RunWith(AndroidJUnit4::class)
class EnhanceEngineTest {

    private lateinit var context: Context
    private lateinit var workspace: File
    private lateinit var outputDir: File

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("enhance")
        outputDir = File(workspace, "Small Light")
    }

    @After
    fun tearDown() {
        TestFixtures.deleteRecursively(workspace)
    }

    @Test
    fun degradedJpegIsEnhancedSameSizeSourceUntouchedAndSecondRunGetsSuffix2() {
        val source = File(workspace, "degraded.jpg")
        writeDegradedJpeg(source, 512, 384)
        val sourceHash = TestFixtures.sha256(source)
        val sourceBytes = source.length()
        val sourceMtime = source.lastModified()
        assertTrue("Source should look like a JPEG", sourceBytes > 0L)

        val processor = EnhanceFileProcessor(
            engine = EnhanceEngine(context),
            outputDir = outputDir,
        )

        val first = processor.process(source, "degraded.jpg")

        assertTrue("Expected Enhanced but was $first", first is EnhanceFileProcessor.Result.Enhanced)
        first as EnhanceFileProcessor.Result.Enhanced
        val firstOutput = File(outputDir, "degraded-big-light.jpg")
        assertEquals(firstOutput.absolutePath, first.output.absolutePath)
        assertTrue(firstOutput.isFile)
        assertTrue(firstOutput.length() > 0L)
        assertEquals(512, first.width)
        assertEquals(384, first.height)
        assertNotEquals("Output must not overwrite the source path", source.absolutePath, first.output.absolutePath)
        assertTrue("Source must remain", source.isFile)
        assertEquals("Source bytes must stay identical", sourceHash, TestFixtures.sha256(source))
        assertEquals(sourceMtime, source.lastModified())
        assertEquals(sourceBytes, source.length())

        val outputBounds = decodeBounds(firstOutput)
        assertEquals(512 to 384, outputBounds)
        val decoded = BitmapFactory.decodeFile(firstOutput.absolutePath)
        assertNotNull("Enhanced output must decode fully", decoded)
        assertFalse(decoded!!.isRecycled)
        decoded.recycle()

        val second = processor.process(source, "degraded.jpg")

        assertTrue("Expected Enhanced but was $second", second is EnhanceFileProcessor.Result.Enhanced)
        second as EnhanceFileProcessor.Result.Enhanced
        val secondOutput = File(outputDir, "degraded-big-light-2.jpg")
        assertEquals(secondOutput.absolutePath, second.output.absolutePath)
        assertTrue(secondOutput.isFile)
        assertTrue("First output must not be overwritten", firstOutput.isFile)
        assertEquals(512 to 384, decodeBounds(secondOutput))
        assertEquals(sourceHash, TestFixtures.sha256(source))
        assertTrue(
            "No temp files should be left behind",
            outputDir.listFiles()?.none { it.name.endsWith(".tmp") } != false,
        )
    }

    @Test
    fun cancelledEnhancementLeavesNoOutputAndSourceUntouched() {
        val source = File(workspace, "cancelled.jpg")
        writeDegradedJpeg(source, 512, 384)
        val sourceHash = TestFixtures.sha256(source)

        val result = EnhanceFileProcessor(
            engine = EnhanceEngine(context),
            outputDir = outputDir,
        ).process(source, "cancelled.jpg", isCancelled = { true })

        assertTrue("Expected Cancelled but was $result", result is EnhanceFileProcessor.Result.Cancelled)
        assertEquals(sourceHash, TestFixtures.sha256(source))
        assertFalse(File(outputDir, "cancelled-big-light.jpg").exists())
        assertFalse("Output folder should not get a partial image", outputDir.listFiles()?.any {
            it.name.endsWith(".jpg")
        } == true)
    }

    private fun writeDegradedJpeg(file: File, width: Int, height: Int) {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = (x * 255 / (width - 1)) and 0xFF
                val g = (y * 255 / (height - 1)) and 0xFF
                val b = ((x + y) * 255 / (width + height - 2)) and 0xFF
                pixels[y * width + x] = Color.rgb(r, g, b)
            }
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            FileOutputStream(file).use { output ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 25, output)
                assertTrue("Could not write degraded JPEG fixture", ok)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeBounds(file: File): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth to options.outHeight
    }
}
