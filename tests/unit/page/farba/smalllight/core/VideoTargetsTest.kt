package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTargetsTest {

    private val space = Policy.spaceSaver
    private val superPolicy = Policy.superSaver

    @Test
    fun `four kay clip is capped to 1080p class without upscaling`() {
        val target = VideoTargets.plan(3840, 2160, space)

        assertEquals(1920, target.width)
        assertEquals(1080, target.height)
        assertEquals(30, target.frameRate)
        assertEquals(
            (1920.0 * 1080.0 * 30.0 * space.effectiveVideoBitsPerPixel).toInt(),
            target.bitrate,
        )
    }

    @Test
    fun `portrait clip keeps its orientation when capped`() {
        val target = VideoTargets.plan(3000, 4000, space)

        assertEquals(1440, target.width)
        assertEquals(1920, target.height)
    }

    @Test
    fun `small clip is never upscaled and dimensions stay even`() {
        assertEquals(640 to 360, VideoTargets.plan(640, 360, space).let { it.width to it.height })
        val target = VideoTargets.plan(1919, 1079, space)
        assertEquals(1918, target.width)
        assertEquals(1078, target.height)
    }

    @Test
    fun `super saver picks a lower bitrate and lower cap than space saver`() {
        val spaceTarget = VideoTargets.plan(3840, 2160, space)
        val superTarget = VideoTargets.plan(3840, 2160, superPolicy)

        assertEquals(1280, superTarget.width)
        assertEquals(720, superTarget.height)
        assertTrue(superTarget.bitrate < spaceTarget.bitrate)
    }

    @Test
    fun `hevc lowers the bitrate by the efficiency factor`() {
        val h264 = VideoTargets.plan(1920, 1080, space)
        val hevc = VideoTargets.plan(1920, 1080, space.copy(videoCodec = VideoCodec.HEVC))

        assertTrue(hevc.bitrate < h264.bitrate)
        assertEquals(
            (h264.bitrate * Policy.HEVC_EFFICIENCY_FACTOR).toInt(),
            hevc.bitrate,
        )
    }

    @Test
    fun `source frame rate is capped at the policy assumed rate`() {
        val sixty = VideoTargets.plan(1920, 1080, space, sourceFps = 60f)
        val twentyFour = VideoTargets.plan(1920, 1080, space, sourceFps = 24f)
        val unknown = VideoTargets.plan(1920, 1080, space, sourceFps = 0f)

        assertEquals(30, sixty.frameRate)
        assertEquals(24, twentyFour.frameRate)
        assertEquals(30, unknown.frameRate)
        assertTrue(twentyFour.bitrate < sixty.bitrate)
    }

    @Test
    fun `bitrate has a floor for tiny clips`() {
        val target = VideoTargets.plan(160, 90, space, sourceFps = 10f)

        assertEquals(VideoTargets.MIN_VIDEO_BITRATE, target.bitrate)
    }

    @Test
    fun `audio is copied when mp4 can carry the source codec`() {
        assertEquals(
            VideoTargets.AudioAction.Copy,
            VideoTargets.audioAction("audio/mp4a-latm"),
        )
        assertEquals(
            VideoTargets.AudioAction.Copy,
            VideoTargets.audioAction("audio/opus"),
        )
        assertEquals(
            VideoTargets.AudioAction.Copy,
            VideoTargets.audioAction("audio/3gpp"),
        )
        assertEquals(
            VideoTargets.AudioAction.Copy,
            VideoTargets.audioAction("AUDIO/VORBIS"),
        )
    }

    @Test
    fun `audio outside mp4 falls back to aac and silence stays silent`() {
        assertEquals(
            VideoTargets.AudioAction.TranscodeAac,
            VideoTargets.audioAction("audio/mpeg"),
        )
        assertEquals(
            VideoTargets.AudioAction.TranscodeAac,
            VideoTargets.audioAction("audio/flac"),
        )
        assertEquals(VideoTargets.AudioAction.None, VideoTargets.audioAction(null))
        assertEquals(VideoTargets.AudioAction.None, VideoTargets.audioAction("   "))
    }

    @Test
    fun `only non-mp4 containers change extension`() {
        assertFalse(VideoTargets.changesContainer("/DCIM/clip.mp4"))
        assertFalse(VideoTargets.changesContainer("/DCIM/clip.M4V"))
        assertTrue(VideoTargets.changesContainer("/DCIM/clip.mov"))
        assertTrue(VideoTargets.changesContainer("/DCIM/clip.webm"))
        assertTrue(VideoTargets.changesContainer("/DCIM/clip"))
    }

    @Test
    fun `container change keeps the directory and avoids occupied targets`() {
        val takes = setOf("/DCIM/clip.mp4", "/DCIM/clip-1.mp4")

        assertEquals(
            "/DCIM/clip.mp4",
            VideoTargets.targetPathForVideo("/DCIM/clip.mov") { false },
        )
        assertEquals(
            "/DCIM/clip-2.mp4",
            VideoTargets.targetPathForVideo("/DCIM/clip.mov") { it in takes },
        )
        assertEquals(
            "/DCIM/clip.mp4",
            VideoTargets.targetPathForVideo("/DCIM/clip.mp4") { true },
        )
        assertEquals(
            "clip.mp4",
            VideoTargets.previewTargetName("/DCIM/clip.mov"),
        )
        assertEquals(
            "clip.mp4",
            VideoTargets.previewTargetName("/DCIM/clip.mp4"),
        )
        assertEquals(
            "clip-1.mp4",
            VideoTargets.previewTargetName("/DCIM/clip.mov") { it == "/DCIM/clip.mp4" },
        )
    }

    @Test
    fun `rotation hints normalise and swap display dimensions on quarter turns`() {
        assertEquals(0, VideoTargets.normalizedRotation(0))
        assertEquals(0, VideoTargets.normalizedRotation(360))
        assertEquals(90, VideoTargets.normalizedRotation(90))
        assertEquals(270, VideoTargets.normalizedRotation(-90))
        assertEquals(90, VideoTargets.normalizedRotation(45))

        assertEquals(1080 to 1920, VideoTargets.displaySize(1920, 1080, 90))
        assertEquals(1080 to 1920, VideoTargets.displaySize(1920, 1080, 270))
        assertEquals(1920 to 1080, VideoTargets.displaySize(1920, 1080, 0))
        assertEquals(1920 to 1080, VideoTargets.displaySize(1920, 1080, 180))
    }

    @Test
    fun `savings require a real shrink over the floor`() {
        assertTrue(VideoTargets.meetsSavings(1_000L, 900L, 0.10))
        assertTrue(VideoTargets.meetsSavings(1_000L, 800L, 0.10))
        assertFalse(VideoTargets.meetsSavings(1_000L, 901L, 0.10))
        assertFalse(VideoTargets.meetsSavings(1_000L, 1_000L, 0.10))
        assertFalse(VideoTargets.meetsSavings(0L, 0L, 0.10))
    }

    @Test
    fun `duration check allows one percent and rejects worse`() {
        assertTrue(VideoTargets.durationWithinOnePercent(0L, 0L))
        assertTrue(VideoTargets.durationWithinOnePercent(10_000L, 10_100L))
        assertTrue(VideoTargets.durationWithinOnePercent(10_000L, 9_900L))
        assertFalse(VideoTargets.durationWithinOnePercent(10_000L, 10_101L))
        assertFalse(VideoTargets.durationWithinOnePercent(10_000L, 0L))
    }

    @Test
    fun `output mime follows the codec choice`() {
        assertEquals(VideoTargets.H264_MIME, VideoTargets.outputVideoMime(VideoCodec.H264))
        assertEquals(VideoTargets.HEVC_MIME, VideoTargets.outputVideoMime(VideoCodec.HEVC))
    }
}
