package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {

    @Test
    fun `super saver trades quality and size for more space`() {
        val space = Policy.spaceSaver
        val superPolicy = Policy.superSaver

        assertTrue(superPolicy.imageQuality < space.imageQuality)
        assertTrue(superPolicy.maxImageDimension < space.maxImageDimension)
        assertTrue(superPolicy.maxVideoLongSide < space.maxVideoLongSide)
        assertTrue(superPolicy.videoBitsPerPixel < space.videoBitsPerPixel)
    }

    @Test
    fun `forMode keeps the mode it was asked for`() {
        assertEquals(CompressionMode.SpaceSaver, Policy.forMode(CompressionMode.SpaceSaver, 34).mode)
        assertEquals(CompressionMode.SuperSaver, Policy.forMode(CompressionMode.SuperSaver, 34).mode)
    }

    @Test
    fun `capabilities follow the Android version`() {
        val api26 = Policy.forMode(CompressionMode.SpaceSaver, 26)
        assertFalse(api26.canDecodeHeic)
        assertFalse(api26.canDecodeAvif)
        assertFalse(api26.canEncodeLosslessWebp)

        val api28 = Policy.forMode(CompressionMode.SpaceSaver, 28)
        assertTrue(api28.canDecodeHeic)
        assertFalse(api28.canEncodeLosslessWebp)

        val api30 = Policy.forMode(CompressionMode.SpaceSaver, 30)
        assertTrue(api30.canEncodeLosslessWebp)
        assertFalse(api30.canDecodeAvif)

        val api31 = Policy.forMode(CompressionMode.SpaceSaver, 31)
        assertTrue(api31.canDecodeAvif)
    }

    @Test
    fun `hevc lowers the effective bitrate by the efficiency factor`() {
        val h264 = Policy.spaceSaver
        val hevc = h264.copy(videoCodec = VideoCodec.HEVC)

        assertEquals(h264.videoBitsPerPixel, h264.effectiveVideoBitsPerPixel, 1e-9)
        assertEquals(
            h264.videoBitsPerPixel * Policy.HEVC_EFFICIENCY_FACTOR,
            hevc.effectiveVideoBitsPerPixel,
            1e-9,
        )
    }

    @Test
    fun `policy id changes when any output knob changes`() {
        val base = Policy.spaceSaver
        val id = base.policyId

        assertTrue(id.isNotBlank())
        assertEquals(id, Policy.spaceSaver.policyId)
        assertNotEquals(id, base.copy(imageQuality = 79).policyId)
        assertNotEquals(id, base.copy(maxImageDimension = 2559).policyId)
        assertNotEquals(id, base.copy(videoCodec = VideoCodec.HEVC).policyId)
        assertNotEquals(id, Policy.superSaver.policyId)
    }

    @Test
    fun `guard rails are not zero`() {
        val policy = Policy.spaceSaver
        assertTrue(policy.minFileBytes > 0)
        assertTrue(policy.minSavingsRatio >= 0.10)
        assertTrue(policy.audioBytesPerSecond > 0)
    }
}
