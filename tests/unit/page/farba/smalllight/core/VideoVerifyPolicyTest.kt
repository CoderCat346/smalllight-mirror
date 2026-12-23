package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoVerifyPolicyTest {

    @Test
    fun `every fifth video from the start is deep verified`() {
        assertTrue(VideoVerifyPolicy.needsDeepVerification(0, VideoCodec.H264))
        assertFalse(VideoVerifyPolicy.needsDeepVerification(1, VideoCodec.H264))
        assertFalse(VideoVerifyPolicy.needsDeepVerification(4, VideoCodec.H264))
        assertTrue(VideoVerifyPolicy.needsDeepVerification(5, VideoCodec.H264))
        assertTrue(VideoVerifyPolicy.needsDeepVerification(10, VideoCodec.H264))
    }

    @Test
    fun `negative ordinals behave like the first video`() {
        assertTrue(VideoVerifyPolicy.needsDeepVerification(-1, VideoCodec.H264))
        assertTrue(VideoVerifyPolicy.needsDeepVerification(-2, VideoCodec.H264))
    }

    @Test
    fun `hevc is always deep verified`() {
        for (ordinal in 0..12) {
            assertTrue(
                "HEVC ordinal $ordinal must be deep-verified",
                VideoVerifyPolicy.needsDeepVerification(ordinal, VideoCodec.HEVC),
            )
        }
    }

    @Test
    fun `basic verification decodes first and last frames only`() {
        assertEquals(listOf(0.0, 1.0), VideoVerifyPolicy.frameFractions(deep = false))
    }

    @Test
    fun `deep verification spreads frames across the whole file`() {
        val fractions = VideoVerifyPolicy.frameFractions(deep = true)

        assertEquals(VideoVerifyPolicy.DEEP_FRAME_COUNT, fractions.size)
        assertEquals(0.0, fractions.first(), 0.0)
        assertEquals(1.0, fractions.last(), 0.0)
        assertEquals(fractions.sorted(), fractions)
        assertEquals(fractions.distinct().size, fractions.size)
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75, 1.0), fractions)
    }
}
