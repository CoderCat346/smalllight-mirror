package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavingsEstimatorTest {

    private val estimator = SavingsEstimator()
    private val space = Policy.spaceSaver
    private val superPolicy = Policy.superSaver
    private val mb = 1024L * 1024L

    private fun image(
        width: Int,
        height: Int,
        sizeBytes: Long,
        mime: String = "image/jpeg",
    ) = MediaCandidate(
        id = 1,
        path = "/storage/emulated/0/DCIM/photo",
        displayName = "photo",
        sizeBytes = sizeBytes,
        kind = MediaKind.Image,
        mimeType = mime,
        dateModifiedSeconds = 1_700_000_000,
        width = width,
        height = height,
        durationMs = 0,
    )

    private fun video(
        width: Int = 3840,
        height: Int = 2160,
        durationMs: Long = 30_000,
        sizeBytes: Long = 150 * mb,
        mime: String = "video/mp4",
    ) = MediaCandidate(
        id = 2,
        path = "/storage/emulated/0/DCIM/clip.mp4",
        displayName = "clip.mp4",
        sizeBytes = sizeBytes,
        kind = MediaKind.Video,
        mimeType = mime,
        dateModifiedSeconds = 1_700_000_000,
        width = width,
        height = height,
        durationMs = durationMs,
    )

    private fun pdf(sizeBytes: Long = 2 * mb) = MediaCandidate(
        id = 3,
        path = "/storage/emulated/0/Documents/scan.pdf",
        displayName = "scan.pdf",
        sizeBytes = sizeBytes,
        kind = MediaKind.Pdf,
        mimeType = "application/pdf",
        dateModifiedSeconds = 1_700_000_000,
        width = 0,
        height = 0,
        durationMs = 0,
    )

    private fun compress(result: Decision): Decision.Compress {
        assertTrue("expected Compress but was $result", result is Decision.Compress)
        return result as Decision.Compress
    }

    private fun skip(result: Decision): SkipReason {
        assertTrue("expected Skip but was $result", result is Decision.Skip)
        return (result as Decision.Skip).reason
    }

    // ----- images -----

    @Test
    fun `twelve megapixel photo shrinks substantially in space saver`() {
        val result = compress(estimator.estimate(image(4032, 3024, 4 * mb), space))

        val expected = estimator.estimateImageBytes(2560, 1920, space.imageQuality)
        assertEquals(expected, result.estimatedBytesAfter)
        assertTrue(result.estimatedBytesAfter in 300_000L..900_000L)
    }

    @Test
    fun `super saver predicts a smaller file than space saver`() {
        val candidate = image(4032, 3024, 4 * mb)
        val spaceAfter = compress(estimator.estimate(candidate, space)).estimatedBytesAfter
        val superAfter = compress(estimator.estimate(candidate, superPolicy)).estimatedBytesAfter

        assertTrue(superAfter < spaceAfter)
    }

    @Test
    fun `image below the cap is not upscaled`() {
        val candidate = image(1000, 800, 2 * mb)
        val result = compress(estimator.estimate(candidate, space))

        assertEquals(estimator.estimateImageBytes(1000, 800, space.imageQuality), result.estimatedBytesAfter)
    }

    @Test
    fun `bigger quality always predicts more bytes`() {
        val low = estimator.estimateImageBytes(2000, 1500, 60)
        val mid = estimator.estimateImageBytes(2000, 1500, 80)
        val high = estimator.estimateImageBytes(2000, 1500, 95)

        assertTrue(low < mid)
        assertTrue(mid < high)
    }

    @Test
    fun `lossless prediction is flatter than the lossy curve`() {
        val pixels = 1080 * 2400
        val lossless = estimator.estimateImageBytes(1080, 2400, 100, lossless = true)

        // Independent of quality, sanity-bounded: 0.5–3 bits per pixel.
        assertEquals(lossless, estimator.estimateImageBytes(1080, 2400, 60, lossless = true))
        assertTrue(lossless > pixels * 0.5 / 8)
        assertTrue(lossless < pixels * 3.0 / 8)
        assertTrue(lossless > estimator.estimateImageBytes(1080, 2400, 80, lossless = false))
    }

    @Test
    fun `more pixels always predict more bytes`() {
        assertTrue(
            estimator.estimateImageBytes(1000, 1000, 80) < estimator.estimateImageBytes(2000, 2000, 80),
        )
    }

    @Test
    fun `small files are skipped before anything else`() {
        assertEquals(SkipReason.TooSmall, skip(estimator.estimate(image(4032, 3024, 300 * 1024L), space)))
        // A tiny PDF is also stopped by the size guard.
        assertEquals(SkipReason.TooSmall, skip(estimator.estimate(pdf(100 * 1024L), space)))
    }

    @Test
    fun `photo already smaller than its predicted output is left alone`() {
        // 4000x3000 at 520 KB is already a very efficient image.
        val candidate = image(4000, 3000, 520 * 1024L)
        assertEquals(SkipReason.AlreadyEfficient, skip(estimator.estimate(candidate, space)))
    }

    @Test
    fun `unsupported image formats are skipped, never forced`() {
        assertEquals(SkipReason.UnsupportedFormat, skip(estimator.estimate(image(2000, 2000, 3 * mb, "image/gif"), space)))
        assertEquals(SkipReason.UnsupportedFormat, skip(estimator.estimate(image(2000, 2000, 3 * mb, "image/svg+xml"), space)))
    }

    @Test
    fun `images without dimensions are skipped`() {
        assertEquals(SkipReason.UnknownDimensions, skip(estimator.estimate(image(0, 0, 3 * mb), space)))
    }

    @Test
    fun `heic is skipped only where it cannot be decoded`() {
        val heic = image(4032, 3024, 2 * mb, "image/heic")

        assertEquals(SkipReason.UnsupportedFormat, skip(estimator.estimate(heic, Policy.forMode(CompressionMode.SpaceSaver, 27))))
        assertTrue(estimator.estimate(heic, Policy.forMode(CompressionMode.SpaceSaver, 28)) is Decision.Compress)
    }

    @Test
    fun `png screenshots need lossless webp support`() {
        val png = image(1080, 2400, 2 * mb, "image/png")

        assertEquals(SkipReason.UnsupportedFormat, skip(estimator.estimate(png, Policy.forMode(CompressionMode.SpaceSaver, 29))))
        assertTrue(estimator.estimate(png, Policy.forMode(CompressionMode.SpaceSaver, 30)) is Decision.Compress)
    }

    @Test
    fun `avif needs Android 12 or newer to decode`() {
        val avif = image(4032, 3024, 3 * mb, "image/avif")

        assertEquals(SkipReason.UnsupportedFormat, skip(estimator.estimate(avif, Policy.forMode(CompressionMode.SpaceSaver, 30))))
        assertTrue(estimator.estimate(avif, Policy.forMode(CompressionMode.SpaceSaver, 31)) is Decision.Compress)
    }

    // ----- videos -----

    @Test
    fun `four kay clip is downscaled to 1080p class and shrinks a lot`() {
        val result = compress(estimator.estimate(video(), space))

        // ~5.6 Mbps video + 128 kbps audio for 30 s ≈ 20.5 MB.
        assertTrue(result.estimatedBytesAfter in 18 * mb..25 * mb)
        assertTrue(result.estimatedBytesAfter < 150 * mb / 4)
    }

    @Test
    fun `super saver predicts a smaller video than space saver`() {
        val spaceAfter = compress(estimator.estimate(video(), space)).estimatedBytesAfter
        val superAfter = compress(estimator.estimate(video(), superPolicy)).estimatedBytesAfter

        assertTrue(superAfter < spaceAfter)
    }

    @Test
    fun `hevc predicts a smaller video than h264`() {
        val hevc = space.copy(videoCodec = VideoCodec.HEVC)
        val h264After = compress(estimator.estimate(video(), space)).estimatedBytesAfter
        val hevcAfter = compress(estimator.estimate(video(), hevc)).estimatedBytesAfter

        assertTrue(hevcAfter < h264After)
    }

    @Test
    fun `small video below the cap is not upscaled`() {
        // 640x360, 5 s, 3 MB source.
        val candidate = video(width = 640, height = 360, durationMs = 5_000, sizeBytes = 3 * mb)
        val result = compress(estimator.estimate(candidate, space))

        val expectedVideoBits = 640.0 * 360.0 * space.assumedFps * space.effectiveVideoBitsPerPixel
        val expected = (expectedVideoBits * 5.0 / 8.0 + space.audioBytesPerSecond * 5.0 + 8_192.0).toLong()
        assertEquals(expected, result.estimatedBytesAfter)
    }

    @Test
    fun `video already lean for its size is left alone`() {
        // 640x360, 10 s, 800 KB is about 0.64 Mbps: predicted output is larger.
        val candidate = video(width = 640, height = 360, durationMs = 10_000, sizeBytes = 800 * 1024L)
        assertEquals(SkipReason.AlreadyEfficient, skip(estimator.estimate(candidate, space)))
    }

    @Test
    fun `video with unknown duration is skipped`() {
        assertEquals(SkipReason.UnknownDuration, skip(estimator.estimate(video(durationMs = 0), space)))
    }

    @Test
    fun `video with unknown dimensions is skipped`() {
        assertEquals(SkipReason.UnknownDimensions, skip(estimator.estimate(video(width = 0, height = 0), space)))
    }

    @Test
    fun `unsupported video containers are skipped`() {
        assertEquals(
            SkipReason.UnsupportedFormat,
            skip(estimator.estimate(video(mime = "video/x-msvideo"), space)),
        )
    }

    @Test
    fun `target video size caps the long side, keeps even dimensions and never upscales`() {
        assertEquals(1920 to 1080, estimator.targetVideoSize(3840, 2160, 1920))
        assertEquals(1440 to 1920, estimator.targetVideoSize(3000, 4000, 1920))
        assertEquals(1000 to 750, estimator.targetVideoSize(1000, 750, 1920))
        // Odd source dimensions round down to even, never up.
        assertEquals(1920 to 1078, estimator.targetVideoSize(1921, 1079, 1920))
    }

    // ----- pdf -----

    @Test
    fun `pdf is estimated conservatively by mode`() {
        val candidate = pdf(10 * mb)
        val spaceAfter = compress(estimator.estimate(candidate, space)).estimatedBytesAfter
        val superAfter = compress(estimator.estimate(candidate, superPolicy)).estimatedBytesAfter

        assertEquals((10 * mb * 0.85).toLong(), spaceAfter)
        assertEquals((10 * mb * 0.70).toLong(), superAfter)
        assertTrue(superAfter < spaceAfter)
    }

    @Test
    fun `non-pdf mime in the pdf collection is skipped`() {
        val wrong = pdf(10 * mb).copy(mimeType = "application/octet-stream")
        assertEquals(SkipReason.UnsupportedFormat, skip(estimator.estimate(wrong, space)))
    }
}
