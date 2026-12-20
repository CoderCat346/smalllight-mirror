package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageTargetsTest {

    private val space = Policy.spaceSaver
    private val superPolicy = Policy.superSaver

    @Test
    fun `twelve megapixel photo is capped at 2560 in space saver`() {
        val decision = ImageTargets.plan(4032, 3024, "image/jpeg", space)
        assertTrue(decision is ImageTargetDecision.Encode)
        val encoding = (decision as ImageTargetDecision.Encode).encoding

        assertEquals(2560, encoding.width)
        assertEquals(1920, encoding.height)
        assertEquals(80, encoding.quality)
        assertFalse(encoding.lossless)
        assertEquals("image/webp", encoding.outputMimeType)
    }

    @Test
    fun `super saver caps at 1600 and lowers quality`() {
        val encoding = (ImageTargets.plan(4032, 3024, "image/jpeg", superPolicy) as ImageTargetDecision.Encode).encoding

        assertEquals(1600, encoding.width)
        assertEquals(1200, encoding.height)
        assertEquals(60, encoding.quality)
    }

    @Test
    fun `portrait images keep their orientation`() {
        val encoding = (ImageTargets.plan(3024, 4032, "image/jpeg", space) as ImageTargetDecision.Encode).encoding

        assertEquals(1920, encoding.width)
        assertEquals(2560, encoding.height)
    }

    @Test
    fun `small images are never upscaled`() {
        val encoding = (ImageTargets.plan(1000, 800, "image/jpeg", space) as ImageTargetDecision.Encode).encoding

        assertEquals(1000, encoding.width)
        assertEquals(800, encoding.height)
    }

    @Test
    fun `png becomes lossless webp only where the platform can encode it`() {
        val unsupported = ImageTargets.plan(1080, 2400, "image/png", Policy.forMode(CompressionMode.SpaceSaver, 29))
        assertEquals(ImageTargetDecision.Skip(SkipReason.UnsupportedFormat), unsupported)

        val decision = ImageTargets.plan(1080, 2400, "image/png", Policy.forMode(CompressionMode.SpaceSaver, 30))
        val encoding = (decision as ImageTargetDecision.Encode).encoding
        assertTrue(encoding.lossless)
        assertEquals(100, encoding.quality)
        assertEquals(1080, encoding.width)
        assertEquals(2400, encoding.height)
    }

    @Test
    fun `heic and avif follow the platform capability flags`() {
        assertEquals(
            ImageTargetDecision.Skip(SkipReason.UnsupportedFormat),
            ImageTargets.plan(4032, 3024, "image/heic", Policy.forMode(CompressionMode.SpaceSaver, 27)),
        )
        assertTrue(ImageTargets.plan(4032, 3024, "image/heic", Policy.forMode(CompressionMode.SpaceSaver, 28)) is ImageTargetDecision.Encode)
        assertTrue(ImageTargets.plan(4032, 3024, "image/avif", Policy.forMode(CompressionMode.SpaceSaver, 31)) is ImageTargetDecision.Encode)
        assertEquals(
            ImageTargetDecision.Skip(SkipReason.UnsupportedFormat),
            ImageTargets.plan(4032, 3024, "image/avif", Policy.forMode(CompressionMode.SpaceSaver, 30)),
        )
    }

    @Test
    fun `unsupported formats and missing dimensions are skipped`() {
        assertEquals(
            ImageTargetDecision.Skip(SkipReason.UnsupportedFormat),
            ImageTargets.plan(2000, 2000, "image/gif", space),
        )
        assertEquals(
            ImageTargetDecision.Skip(SkipReason.UnknownDimensions),
            ImageTargets.plan(0, 2000, "image/jpeg", space),
        )
        assertEquals(
            ImageTargetDecision.Skip(SkipReason.UnknownDimensions),
            ImageTargets.plan(2000, 0, "image/jpeg", space),
        )
    }

    @Test
    fun `output names change the extension to webp`() {
        assertEquals("photo.webp", ImageTargets.outputName("photo.jpg"))
        assertEquals("photo.webp", ImageTargets.outputName("photo.JPEG"))
        assertEquals("IMG_2026.01.02.webp", ImageTargets.outputName("IMG_2026.01.02.png"))
        assertEquals("already.webp", ImageTargets.outputName("already.webp"))
        assertEquals("already.webp", ImageTargets.outputName("already.WEBP"))
        assertEquals("noext.webp", ImageTargets.outputName("noext"))
        assertEquals(".hidden.webp", ImageTargets.outputName(".hidden"))
    }
}
