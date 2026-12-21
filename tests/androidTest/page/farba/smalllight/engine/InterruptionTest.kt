package page.farba.smalllight.engine

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import page.farba.smalllight.TestFixtures
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.PathPolicy
import page.farba.smalllight.core.Policy
import page.farba.smalllight.data.JournalDatabase
import page.farba.smalllight.data.JournalRepository
import java.io.File

/**
 * Simulates a process kill in the middle of an image encode: the temp file and
 * journal row exist, but verification/move never ran. The next start's
 * `sweepInterrupted` must remove the temp and row, leave the original
 * byte-identical, and allow a normal retry.
 */
@RunWith(AndroidJUnit4::class)
class InterruptionTest {

    private lateinit var context: Context
    private lateinit var workspace: File
    private lateinit var journal: JournalRepository
    private val policy: Policy
        get() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("interruption")
        journal = JournalRepository(context)
        runBlocking(Dispatchers.IO) { JournalDatabase.get(context).clearAllTables() }
    }

    @After
    fun tearDown() {
        runBlocking(Dispatchers.IO) { JournalDatabase.get(context).clearAllTables() }
        TestFixtures.deleteRecursively(workspace)
    }

    @Test
    fun killedEncodeTempIsSweptWithoutDamageAndRetrySucceeds() = runBlocking {
        val source = TestFixtures.copyAsset("photo-portrait.jpg", workspace)
        val sourceHash = TestFixtures.sha256(source)
        val sourceMtime = 1_700_000_000_000L
        source.setLastModified(sourceMtime)
        val candidate = MediaCandidate(
            id = 1L,
            path = source.absolutePath,
            displayName = source.name,
            sizeBytes = source.length(),
            kind = MediaKind.Image,
            mimeType = "image/jpeg",
            dateModifiedSeconds = source.lastModified() / 1000L,
            width = 1600,
            height = 1200,
            durationMs = 0L,
            volume = MediaCandidate.VOLUME_EXTERNAL,
        )
        val target = ImageFileProcessor.targetFor(source)
        val temp = File(PathPolicy.tempPathFor(source.absolutePath))

        journal.beginEncoding(candidate, policy, target.absolutePath)

        // The encode writes the hidden temp and fsyncs; the process dies before
        // verification, metadata copy or the atomic rename.
        val encoded = ImageEngine().encode(source, temp, policy, "image/jpeg")
        assertTrue("Encode must produce a temp, got $encoded", encoded is ImageEngine.Outcome.Encoded)
        assertTrue(temp.isFile)
        assertTrue(temp.length() > 0L)
        assertFalse("The target name must not exist mid-encode", target.exists())
        assertEquals(sourceHash, TestFixtures.sha256(source))
        assertEquals(sourceMtime, source.lastModified())

        val sweep = journal.sweepInterrupted()

        assertEquals(1, sweep.cleanedTempFiles)
        assertEquals(0, sweep.completedMoves)
        assertFalse("Partial temp must be removed on next start", temp.exists())
        assertTrue(source.isFile)
        assertEquals(sourceHash, TestFixtures.sha256(source))
        assertEquals(sourceMtime, source.lastModified())
        assertNull(
            "Interrupted encoding row should be dropped so the file is retried",
            journal.findHandled(candidate, policy, source, checkIdentity = false),
        )

        val sourceBytes = source.length()
        val result = ImageFileProcessor().process(source, target, policy, "image/jpeg")
        assertTrue("Retry after sweep should compress, got $result", result is ImageFileProcessor.Result.Compressed)
        result as ImageFileProcessor.Result.Compressed
        assertTrue(result.target.isFile)
        assertFalse(source.exists())
        assertFalse(temp.exists())
        assertTrue(target.length() < sourceBytes)
        assertTrue(decodeBounds(target).first > 0)
    }

    private fun decodeBounds(file: File): Pair<Int, Int> {
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth to options.outHeight
    }
}
