package page.farba.smalllight.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import page.farba.smalllight.TestFixtures
import page.farba.smalllight.core.CompressionMarker
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.Policy
import java.io.File
import kotlin.math.log10

@RunWith(AndroidJUnit4::class)
class ImageEngineTest {

    private lateinit var workspace: File

    @Before
    fun setUp() {
        workspace = TestFixtures.newWorkspace("engine")
    }

    @After
    fun tearDown() {
        TestFixtures.deleteRecursively(workspace)
    }

    private fun spacePolicy() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)
    private fun superPolicy() = Policy.forMode(CompressionMode.SuperSaver, Build.VERSION.SDK_INT)

    private fun decodeBounds(file: File): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth to options.outHeight
    }

    @Test
    fun portraitPhotoIsRotatedByExifAndReplacedByWebp() {
        val source = TestFixtures.copyAsset("photo-portrait.jpg", workspace)
        val originalBytes = source.length()
        val target = ImageFileProcessor.targetFor(source)
        assertEquals(File(workspace, "photo-portrait.webp").absolutePath, target.absolutePath)

        val result = ImageFileProcessor().process(source, target, spacePolicy(), "image/jpeg")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        result as ImageFileProcessor.Result.Compressed
        assertTrue(result.sourceDeleted)
        assertFalse("Original .jpg must be gone after webp is in place", source.exists())
        assertTrue(target.isFile)
        assertTrue("Output must be at least 10% smaller", target.length() < originalBytes * 0.9)
        assertFalse(File(workspace, ".photo-portrait.jpg.smalllight.tmp").exists())

        // Stored pixels are 1600x1200 with orientation 6; displayed is portrait 1200x1600.
        assertEquals(1200 to 1600, decodeBounds(target))
        val decoded: Bitmap? = BitmapFactory.decodeFile(target.absolutePath)
        assertNotNull("Output must decode fully", decoded)
        assertEquals(1200, decoded!!.width)
        assertEquals(1600, decoded.height)
        decoded.recycle()

        val exif = ExifInterface(target.absolutePath)
        assertEquals(
            ExifInterface.ORIENTATION_NORMAL,
            exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED),
        )
        assertEquals("2026:12:19 08:30:00", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("SmallLight", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertNotNull("GPS latitude should survive", exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNotNull("GPS longitude should survive", exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE))

        val marker = CompressionMarker.extractFromXmp(exif.getAttribute(ExifInterface.TAG_XMP))
        val parsed = CompressionMarker.parse(marker)
        assertNotNull("Embedded marker should be present", parsed)
        assertEquals(originalBytes, parsed!!.originalBytes)
        assertEquals(spacePolicy().policyId, parsed.policyId)

        // Second pass with the same policy is refused by the marker.
        val second = ImageFileProcessor().process(target, ImageFileProcessor.targetFor(target), spacePolicy(), "image/webp")
        assertTrue("Expected Skipped but was $second", second is ImageFileProcessor.Result.Skipped)
        assertEquals(ErrorCode.AlreadyCompressed, (second as ImageFileProcessor.Result.Skipped).code)
    }

    @Test
    fun superSaverDownscalesWidePhotoTo1600AndKeepsCaptureData() {
        val source = TestFixtures.copyAsset("photo-wide.jpg", workspace)
        val target = ImageFileProcessor.targetFor(source)

        val result = ImageFileProcessor().process(source, target, superPolicy(), "image/jpeg")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        assertEquals(1600 to 1200, decodeBounds(target))
        val exif = ExifInterface(target.absolutePath)
        assertEquals("2026:12:20 10:11:12", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertNotNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertTrue(
            "Super saver output should be smaller than space saver's target",
            target.length() < 300_000L,
        )
    }

    @Test
    fun spaceSaverKeepsWidePhotoAtItsOriginalResolution() {
        val source = TestFixtures.copyAsset("photo-wide.jpg", workspace)
        val target = ImageFileProcessor.targetFor(source)

        val result = ImageFileProcessor().process(source, target, spacePolicy(), "image/jpeg")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        // 2400 is below the 2560 space-saver cap, so no downscale.
        assertEquals(2400 to 1800, decodeBounds(target))
    }

    @Test
    fun pngScreenshotBecomesLosslessWebp() {
        assumeTrue("Lossless WebP encoding needs Android 11+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val source = TestFixtures.copyAsset("screenshot.png", workspace)
        val before = BitmapFactory.decodeFile(source.absolutePath)
        assertNotNull(before)
        val samples = listOf(
            0 to 0,
            540 to 100,
            100 to 300,
            600 to 1200,
            500 to 2300,
        ).map { (x, y) -> before!!.getPixel(x, y) }

        val target = ImageFileProcessor.targetFor(source)
        val result = ImageFileProcessor().process(source, target, spacePolicy(), "image/png")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        assertEquals(1080 to 2400, decodeBounds(target))
        val after = BitmapFactory.decodeFile(target.absolutePath)
        assertNotNull(after)
        samples.forEachIndexed { index, expected ->
            val (x, y) = listOf(
                0 to 0, 540 to 100, 100 to 300, 600 to 1200, 500 to 2300,
            )[index]
            assertEquals("Lossless WebP must preserve pixel at $x,$y", expected, after!!.getPixel(x, y))
        }
        before.recycle()
        after!!.recycle()
    }

    @Test
    fun spaceSaverWidePhotoMeetsLumaPsnrFloor() {
        val source = TestFixtures.copyAsset("photo-wide.jpg", workspace)
        val reference = File(workspace, "reference-space.jpg")
        source.copyTo(reference, overwrite = true)
        val target = ImageFileProcessor.targetFor(source)

        val result = ImageFileProcessor().process(source, target, spacePolicy(), "image/jpeg")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        assertEquals(2400 to 1800, decodeBounds(target))
        val psnr = lumaPsnr(reference, target)
        assertTrue(
            "Space saver luma PSNR ${"%.2f".format(psnr)} dB is below the 40 dB floor",
            psnr >= SPACE_SAVER_PSNR_FLOOR,
        )
    }

    @Test
    fun superSaverWidePhotoMeetsLumaPsnrFloor() {
        val source = TestFixtures.copyAsset("photo-wide.jpg", workspace)
        val reference = File(workspace, "reference-super.jpg")
        source.copyTo(reference, overwrite = true)
        val target = ImageFileProcessor.targetFor(source)

        val result = ImageFileProcessor().process(source, target, superPolicy(), "image/jpeg")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        assertEquals(1600 to 1200, decodeBounds(target))
        val psnr = lumaPsnr(reference, target)
        assertTrue(
            "Super saver luma PSNR ${"%.2f".format(psnr)} dB is below the 32 dB floor",
            psnr >= SUPER_SAVER_PSNR_FLOOR,
        )
    }

    /**
     * Luma PSNR between the source (scaled to the output's dimensions when the
     * policy downscales) and the compressed output, sampled every second pixel
     * so the 2400 px fixture stays fast on low-end devices.
     */
    private fun lumaPsnr(sourceFile: File, outputFile: File): Double {
        val decodedReference = BitmapFactory.decodeFile(sourceFile.absolutePath)
        assertNotNull("Reference image must decode", decodedReference)
        val decodedOutput = BitmapFactory.decodeFile(outputFile.absolutePath)
        assertNotNull("Compressed output must decode", decodedOutput)
        var reference = decodedReference!!
        val output = decodedOutput!!
        try {
            if (reference.width != output.width || reference.height != output.height) {
                val scaled = Bitmap.createScaledBitmap(reference, output.width, output.height, true)
                if (scaled !== reference) {
                    reference.recycle()
                    reference = scaled
                }
            }
            val width = output.width
            val height = output.height
            val referenceRow = IntArray(width)
            val outputRow = IntArray(width)
            var squaredError = 0.0
            var samples = 0L
            for (y in 0 until height step 2) {
                reference.getPixels(referenceRow, 0, width, 0, y, width, 1)
                output.getPixels(outputRow, 0, width, 0, y, width, 1)
                for (x in 0 until width step 2) {
                    val a = referenceRow[x]
                    val b = outputRow[x]
                    val lumaA = 0.299 * ((a shr 16) and 0xFF) +
                        0.587 * ((a shr 8) and 0xFF) +
                        0.114 * (a and 0xFF)
                    val lumaB = 0.299 * ((b shr 16) and 0xFF) +
                        0.587 * ((b shr 8) and 0xFF) +
                        0.114 * (b and 0xFF)
                    val diff = lumaA - lumaB
                    squaredError += diff * diff
                    samples++
                }
            }
            val mse = squaredError / samples
            return if (mse <= 0.0) 99.0 else 10.0 * log10(255.0 * 255.0 / mse)
        } finally {
            reference.recycle()
            output.recycle()
        }
    }

    private companion object {
        const val SPACE_SAVER_PSNR_FLOOR = 40.0
        const val SUPER_SAVER_PSNR_FLOOR = 32.0
    }
}
