package page.farba.smalllight.engine

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import page.farba.smalllight.TestFixtures
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.Policy
import java.io.File

@RunWith(AndroidJUnit4::class)
class ReplacePipelineTest {

    private lateinit var workspace: File

    @Before
    fun setUp() {
        workspace = TestFixtures.newWorkspace("replace")
    }

    @After
    fun tearDown() {
        TestFixtures.deleteRecursively(workspace)
    }

    private fun spacePolicy() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)

    @Test
    fun noSavingsLeavesOriginalByteIdenticalAndNoTemp() {
        val source = TestFixtures.copyAsset("photo-portrait.jpg", workspace)
        val beforeHash = TestFixtures.sha256(source)
        val beforeModified = source.lastModified()
        // An impossible savings bar forces verification to reject the output.
        val policy = spacePolicy().copy(minSavingsRatio = 0.99)
        val target = ImageFileProcessor.targetFor(source)

        val result = ImageFileProcessor().process(source, target, policy, "image/jpeg")

        assertTrue("Expected Failed but was $result", result is ImageFileProcessor.Result.Failed)
        assertEquals(ErrorCode.NoSavings, (result as ImageFileProcessor.Result.Failed).code)
        assertTrue(source.isFile)
        assertEquals(beforeHash, TestFixtures.sha256(source))
        assertEquals(beforeModified, source.lastModified())
        assertFalse("No target may be created", target.exists())
        assertFalse(
            "Temp file must be removed",
            File(workspace, ".photo-portrait.jpg.smalllight.tmp").exists(),
        )
    }

    @Test
    fun undecodableFileIsRejectedWithoutTouchingIt() {
        val source = TestFixtures.copyAsset("notes.txt", workspace, "broken.jpg")
        val beforeHash = TestFixtures.sha256(source)
        val target = ImageFileProcessor.targetFor(source)

        val result = ImageFileProcessor().process(source, target, spacePolicy(), "image/jpeg")

        assertTrue("Expected Failed but was $result", result is ImageFileProcessor.Result.Failed)
        assertEquals(ErrorCode.DecodeFailed, (result as ImageFileProcessor.Result.Failed).code)
        assertTrue(source.isFile)
        assertEquals(beforeHash, TestFixtures.sha256(source))
        assertFalse(target.exists())
        assertFalse(File(workspace, ".broken.jpg.smalllight.tmp").exists())
    }

    @Test
    fun staleTempFileFromACrashIsReplacedNotTrusted() {
        val source = TestFixtures.copyAsset("photo-portrait.jpg", workspace)
        val stale = File(workspace, ".photo-portrait.jpg.smalllight.tmp")
        stale.writeText("partial garbage from a dead encode")
        val target = ImageFileProcessor.targetFor(source)

        val result = ImageFileProcessor().process(source, target, spacePolicy(), "image/jpeg")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        assertFalse(stale.exists())
        assertTrue(target.isFile)
    }

    @Test
    fun existingWebpTargetWithSameNameGetsSuffixAndDoesNotOverwrite() {
        val source = TestFixtures.copyAsset("photo-wide.jpg", workspace)
        val occupant = File(workspace, "photo-wide.webp")
        occupant.writeText("someone else's file")
        val occupantHash = TestFixtures.sha256(occupant)

        val target = ImageFileProcessor.targetFor(source)
        assertEquals("photo-wide-1.webp", target.name)

        val result = ImageFileProcessor().process(source, target, spacePolicy(), "image/jpeg")

        assertTrue("Expected Compressed but was $result", result is ImageFileProcessor.Result.Compressed)
        assertTrue(target.isFile)
        assertTrue(occupant.isFile)
        assertEquals(occupantHash, TestFixtures.sha256(occupant))
        assertFalse(source.exists())
    }
}
