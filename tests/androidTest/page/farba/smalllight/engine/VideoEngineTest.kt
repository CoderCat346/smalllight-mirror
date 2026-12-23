package page.farba.smalllight.engine

import android.media.MediaCodecList
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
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
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.Mp4Files
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.VideoCodec
import page.farba.smalllight.core.VideoTargets
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class VideoEngineTest {

    private lateinit var workspace: File

    @Before
    fun setUp() {
        workspace = TestFixtures.newWorkspace("video-engine")
    }

    @After
    fun tearDown() {
        TestFixtures.deleteRecursively(workspace)
    }

    private fun spacePolicy() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)

    private fun processor() = VideoFileProcessor(TestFixtures.targetContext())

    private fun requireH264Encoder() {
        val available = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                info.isEncoder &&
                    info.supportedTypes.any { it.equals(VideoTargets.H264_MIME, ignoreCase = true) }
            }
        } catch (_: Exception) {
            false
        }
        assumeTrue("This device has no H.264 encoder", available)
    }

    @Test
    fun mp4ClipTranscodesVerifiesAndPreservesMarkerAndMtime() = runBlocking {
        requireH264Encoder()
        val source = TestFixtures.copyAsset("clip-3s.mp4", workspace)
        val originalBytes = source.length()
        val originalMtime = 1_700_000_123_000L
        assertTrue(source.setLastModified(originalMtime))
        val policy = spacePolicy()
        val target = VideoFileProcessor.targetFor(source)
        assertEquals(source.absolutePath, target.absolutePath)

        val result = processor().process(
            source = source,
            target = target,
            policy = policy,
            declaredMime = "video/mp4",
            deepVerify = true,
        )

        assertTrue("Expected Compressed but was $result", result is VideoFileProcessor.Result.Compressed)
        result as VideoFileProcessor.Result.Compressed
        assertTrue(result.sourceDeleted)
        assertTrue("Output must be at least 10% smaller", result.outputBytes < originalBytes * 0.9)
        assertEquals(target.absolutePath, result.target.absolutePath)
        assertEquals(VideoTargets.H264_MIME, result.outputVideoMime)
        assertEquals(VideoTargets.AudioAction.Copy, result.audioAction)
        assertTrue(result.deepVerified)
        assertFalse(
            "Temp file must be moved or deleted",
            File(workspace, ".clip-3s.mp4.smalllight.tmp").exists(),
        )

        val marker = Mp4Files.readXmpMarker(target)
        assertEquals(CompressionMarker.encode(originalBytes, policy.policyId), marker)
        val timestamps = Mp4Files.readMvhdTimestamps(target)
        assertNotNull("MP4 creation timestamps must be written", timestamps)
        assertTrue(timestamps!!.creationMs > 0L)
        assertTrue(
            "mtime must be preserved",
            abs(target.lastModified() - originalMtime) <= 2_000L,
        )

        val info = VideoProbe().probe(target)
        assertNotNull("Output must be probeable", info)
        assertEquals(480, info!!.displayWidth)
        assertEquals(270, info.displayHeight)
        assertEquals("audio/mp4a-latm", info.audioMime)
        assertTrue(
            "Duration should stay within 1%",
            VideoTargets.durationWithinOnePercent(3_000L, info.durationMs),
        )

        val second = processor().process(
            source = target,
            target = VideoFileProcessor.targetFor(target),
            policy = policy,
            declaredMime = "video/mp4",
            deepVerify = true,
        )
        assertTrue("Expected Skipped but was $second", second is VideoFileProcessor.Result.Skipped)
        assertEquals(
            ErrorCode.AlreadyCompressed,
            (second as VideoFileProcessor.Result.Skipped).code,
        )
    }

    @Test
    fun rotatedClipKeepsDisplayOrientationAfterCompression() = runBlocking {
        requireH264Encoder()
        val source = TestFixtures.copyAsset("clip-rotated.mp4", workspace)
        val before = VideoProbe().probe(source)
        assertNotNull("Fixture should be probeable", before)
        assertEquals(180, before!!.displayWidth)
        assertEquals(320, before.displayHeight)

        val target = VideoFileProcessor.targetFor(source)
        val result = processor().process(
            source = source,
            target = target,
            policy = spacePolicy(),
            declaredMime = "video/mp4",
            deepVerify = true,
        )

        assertTrue("Expected Compressed but was $result", result is VideoFileProcessor.Result.Compressed)
        val after = VideoProbe().probe(target)
        assertNotNull("Output must be probeable", after)
        assertEquals(180, after!!.displayWidth)
        assertEquals(320, after.displayHeight)
        assertEquals(VideoTargets.AudioAction.Copy, (result as VideoFileProcessor.Result.Compressed).audioAction)
    }

    @Test
    fun movContainerMovesToMp4AndRemovesOriginalName() = runBlocking {
        requireH264Encoder()
        val source = TestFixtures.copyAsset("clip-mov.mov", workspace)
        val originalBytes = source.length()
        val policy = spacePolicy()
        val target = VideoFileProcessor.targetFor(source)
        assertEquals(File(workspace, "clip-mov.mp4").absolutePath, target.absolutePath)
        assertTrue(VideoTargets.changesContainer(source.absolutePath))

        val result = processor().process(
            source = source,
            target = target,
            policy = policy,
            declaredMime = "video/quicktime",
            deepVerify = true,
        )

        assertTrue("Expected Compressed but was $result", result is VideoFileProcessor.Result.Compressed)
        result as VideoFileProcessor.Result.Compressed
        assertTrue(result.sourceDeleted)
        assertFalse("Old .mov name must be gone", source.exists())
        assertTrue(target.isFile)
        assertTrue("Output must be at least 10% smaller", target.length() < originalBytes * 0.9)
        assertEquals(
            CompressionMarker.encode(originalBytes, policy.policyId),
            Mp4Files.readXmpMarker(target),
        )
        val info = VideoProbe().probe(target)
        assertNotNull(info)
        assertEquals(320, info!!.displayWidth)
        assertEquals(180, info.displayHeight)
        assertEquals("audio/mp4a-latm", info.audioMime)
    }

    @Test
    fun truncatedInputFailsWithoutTouchingTheOriginal() = runBlocking {
        val source = TestFixtures.copyAsset("clip-truncated.mp4", workspace)
        val beforeHash = TestFixtures.sha256(source)
        val beforeBytes = source.length()
        val target = VideoFileProcessor.targetFor(source)

        val result = processor().process(
            source = source,
            target = target,
            policy = spacePolicy(),
            declaredMime = "video/mp4",
            deepVerify = true,
        )

        assertFalse(
            "A truncated video must never be reported as compressed: $result",
            result is VideoFileProcessor.Result.Compressed,
        )
        assertTrue(source.isFile)
        assertEquals(beforeBytes, source.length())
        assertEquals(beforeHash, TestFixtures.sha256(source))
        assertFalse(File(workspace, ".clip-truncated.mp4.smalllight.tmp").exists())
    }

    @Test
    fun hevcIsRejectedUnlessDeepVerificationIsRequested() = runBlocking {
        val source = TestFixtures.copyAsset("clip-3s.mp4", workspace)
        val policy = spacePolicy().copy(videoCodec = VideoCodec.HEVC)

        val result = processor().process(
            source = source,
            target = VideoFileProcessor.targetFor(source),
            policy = policy,
            declaredMime = "video/mp4",
            deepVerify = false,
        )

        assertTrue("Expected Failed but was $result", result is VideoFileProcessor.Result.Failed)
        assertEquals(ErrorCode.VerifyFailed, (result as VideoFileProcessor.Result.Failed).code)
        assertTrue(source.isFile)
        assertEquals(0L, result.sourceBytes - source.length())
    }
}
