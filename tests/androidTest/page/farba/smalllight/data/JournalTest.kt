package page.farba.smalllight.data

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
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.FileFingerprint
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.PathPolicy
import page.farba.smalllight.core.Policy
import java.io.File

@RunWith(AndroidJUnit4::class)
class JournalTest {

    private lateinit var context: android.content.Context
    private lateinit var workspace: File
    private lateinit var journal: JournalRepository
    private lateinit var dao: JournalDao

    private val policy: Policy
        get() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("journal")
        journal = JournalRepository(context)
        dao = JournalDatabase.get(context).journalDao()
        clearJournal()
    }

    @After
    fun tearDown() {
        clearJournal()
        TestFixtures.deleteRecursively(workspace)
    }

    private fun clearJournal() {
        runBlocking(Dispatchers.IO) {
            JournalDatabase.get(context).clearAllTables()
        }
    }

    private fun candidate(
        file: File,
        kind: MediaKind = MediaKind.Image,
        id: Long = 1L,
        mime: String = "image/jpeg",
        displayName: String = file.name,
        listedSize: Long = file.length(),
        listedMtime: Long = file.lastModified() / 1000L,
    ) = MediaCandidate(
        id = id,
        path = file.absolutePath,
        displayName = displayName,
        sizeBytes = listedSize,
        kind = kind,
        mimeType = mime,
        dateModifiedSeconds = listedMtime,
        width = 1600,
        height = 1200,
        durationMs = 0L,
    )

    @Test
    fun encodingToDoneMigratesKeyAndFastPathFindsOutput() = runBlocking {
        val source = File(workspace, "photo.jpg").apply {
            writeBytes(ByteArray(2048) { it.toByte() })
            setLastModified(1_700_000_000_000L)
        }
        val target = File(workspace, "photo.webp").apply {
            writeBytes(ByteArray(900) { (it * 3).toByte() })
            setLastModified(1_700_000_005_000L)
        }
        val sourceCandidate = candidate(source)
        val oldKey = journal.key(sourceCandidate.volume, sourceCandidate.path)
        val targetKey = journal.key(sourceCandidate.volume, target.absolutePath)

        journal.beginEncoding(sourceCandidate, policy, target.absolutePath)
        val encoding = dao.get(oldKey)
        assertNotNull(encoding)
        assertEquals("encoding", encoding!!.status)
        assertEquals(target.absolutePath, encoding.targetPath)
        assertEquals(sourceCandidate.path, encoding.originalPath)
        assertEquals(sourceCandidate.sizeBytes, encoding.sizeBefore)
        assertNull(encoding.sizeAfter)

        journal.recordCompressed(sourceCandidate, policy, target.absolutePath, target.length())

        assertNull("Old extension key must be migrated away", dao.get(oldKey))
        val done = dao.get(targetKey)
        assertNotNull(done)
        assertEquals("done", done!!.status)
        assertEquals(target.absolutePath, done.path)
        assertEquals(sourceCandidate.path, done.originalPath)
        assertNull(done.targetPath)
        assertEquals(sourceCandidate.sizeBytes, done.sizeBefore)
        assertEquals(target.length(), done.sizeAfter)
        assertEquals(target.lastModified() / 1000L, done.mtimeAfter)
        assertEquals(FileFingerprint.compute(target), done.fingerprint)
        assertEquals(policy.policyId, done.policyId)

        val outputCandidate = candidate(
            target,
            id = sourceCandidate.id,
            mime = "image/webp",
            displayName = target.name,
        )
        assertTrue(
            journal.findHandled(outputCandidate, policy, target) is JournalRepository.Handled.AlreadyDone,
        )
        assertEquals(
            setOf(target.absolutePath),
            journal.handledPaths(policy, listOf(outputCandidate)),
        )

        target.writeBytes(ByteArray(42) { 7 })
        assertNull("Changed size must not be treated as already handled", journal.findHandled(outputCandidate, policy, target))
        assertTrue(journal.handledPaths(policy, listOf(outputCandidate)).isEmpty())
    }

    @Test
    fun skippedAndFailedRowsHaveDistinctStatusAndHandling() = runBlocking {
        val skippedFile = File(workspace, "skip.jpg").apply {
            writeBytes(ByteArray(4096))
            setLastModified(1_700_000_100_000L)
        }
        val skippedCandidate = candidate(skippedFile, id = 2L)
        journal.recordSkipped(
            skippedCandidate,
            policy,
            ErrorCode.NoSavings,
            "Not enough to gain",
        )
        val skipped = dao.get(journal.key(skippedCandidate.volume, skippedCandidate.path))
        assertEquals("skipped", skipped!!.status)
        assertEquals(ErrorCode.NoSavings.wire, skipped.errorCode)
        val handled = journal.findHandled(skippedCandidate, policy, skippedFile)
        assertTrue(handled is JournalRepository.Handled.Skipped)
        handled as JournalRepository.Handled.Skipped
        assertEquals(ErrorCode.NoSavings, handled.code)
        assertEquals("Not enough to gain", handled.message)
        assertTrue(journal.handledPaths(policy, listOf(skippedCandidate)).contains(skippedFile.absolutePath))

        val failedFile = File(workspace, "failed.jpg").apply {
            writeBytes(ByteArray(2048))
            setLastModified(1_700_000_200_000L)
        }
        val failedCandidate = candidate(failedFile, id = 3L)
        journal.recordFailed(failedCandidate, policy, ErrorCode.DecodeFailed, "Broken file")
        val failed = dao.get(journal.key(failedCandidate.volume, failedCandidate.path))
        assertEquals("failed", failed!!.status)
        assertEquals(ErrorCode.DecodeFailed.wire, failed.errorCode)
        assertNull("Failed files are not handled and must be retried", journal.findHandled(failedCandidate, policy, failedFile))
        assertTrue(journal.handledPaths(policy, listOf(failedCandidate)).isEmpty())
    }

    @Test
    fun markerConfirmedDoneIsRecordedForTheFastPath() = runBlocking {
        val file = File(workspace, "marked.webp").apply {
            writeBytes(ByteArray(1024) { it.toByte() })
            setLastModified(1_700_000_300_000L)
        }
        val candidate = candidate(file, id = 4L, mime = "image/webp")
        val fingerprint = FileFingerprint.compute(file)

        journal.recordAlreadyDone(
            candidate = candidate,
            policy = policy,
            currentBytes = file.length(),
            currentMtimeSeconds = file.lastModified() / 1000L,
            fingerprint = fingerprint,
        )

        val row = dao.get(journal.key(candidate.volume, candidate.path))
        assertNotNull(row)
        assertEquals("done", row!!.status)
        assertEquals(file.length(), row.sizeAfter)
        assertEquals(fingerprint, row.fingerprint)
        assertTrue(journal.findHandled(candidate, policy, file) is JournalRepository.Handled.AlreadyDone)
        assertTrue(journal.handledPaths(policy, listOf(candidate)).contains(file.absolutePath))
    }

    @Test
    fun sweepInterruptedCleansTempRecoversMovedTargetAndDropsSamePathRow() = runBlocking {
        // State A: killed after temp existed, before original was touched.
        val sourceA = File(workspace, "a.jpg").apply { writeBytes(ByteArray(3000) { it.toByte() }) }
        val hashA = TestFixtures.sha256(sourceA)
        val candidateA = candidate(sourceA, id = 10L)
        val tempA = File(PathPolicy.tempPathFor(sourceA.absolutePath)).apply { writeText("partial") }
        journal.beginEncoding(candidateA, policy, sourceA.absolutePath)

        // State B: killed after the new-extension target was moved, before
        // the old original was removed or the journal row migrated.
        val sourceB = File(workspace, "b.jpg").apply { writeBytes(ByteArray(5000) { (it * 7).toByte() }) }
        val targetB = File(workspace, "b.webp").apply { writeBytes(ByteArray(2100) { (it * 5).toByte() }) }
        val candidateB = candidate(sourceB, id = 11L)
        val tempB = File(PathPolicy.tempPathFor(sourceB.absolutePath)).apply { writeText("partial") }
        journal.beginEncoding(candidateB, policy, targetB.absolutePath)

        // State C: same-path rename already completed; no temp remains.
        val sourceC = File(workspace, "c.webp").apply { writeBytes(ByteArray(1500) { it.toByte() }) }
        val hashC = TestFixtures.sha256(sourceC)
        val candidateC = candidate(sourceC, id = 12L, mime = "image/webp")
        journal.beginEncoding(candidateC, policy, sourceC.absolutePath)

        val sweep = journal.sweepInterrupted()

        assertEquals(2, sweep.cleanedTempFiles)
        assertEquals(1, sweep.completedMoves)
        assertFalse(tempA.exists())
        assertFalse(tempB.exists())
        assertTrue(sourceA.isFile)
        assertEquals(hashA, TestFixtures.sha256(sourceA))
        assertNull(dao.get(journal.key(candidateA.volume, candidateA.path)))

        assertFalse("Old source must be removed after completed move", sourceB.exists())
        assertTrue(targetB.isFile)
        assertNull(dao.get(journal.key(candidateB.volume, candidateB.path)))
        val movedB = dao.get(journal.key(candidateB.volume, targetB.absolutePath))
        assertNotNull(movedB)
        assertEquals("done", movedB!!.status)
        assertEquals(targetB.absolutePath, movedB.path)
        assertNull(movedB.targetPath)
        assertEquals(targetB.length(), movedB.sizeAfter)
        assertEquals(FileFingerprint.compute(targetB), movedB.fingerprint)

        assertTrue(sourceC.isFile)
        assertEquals(hashC, TestFixtures.sha256(sourceC))
        assertNull("Same-path crash row is dropped for marker confirmation", dao.get(journal.key(candidateC.volume, candidateC.path)))
    }

    @Test
    fun removePathDropsOnlyTheRemovedDuplicateRows() = runBlocking {
        val removed = File(workspace, "removed.jpg").apply { writeBytes(ByteArray(1000)) }
        val kept = File(workspace, "kept.jpg").apply { writeBytes(ByteArray(1000)) }
        val removedCandidate = candidate(removed, id = 20L)
        val keptCandidate = candidate(kept, id = 21L)

        journal.recordSkipped(removedCandidate, policy, ErrorCode.NoSavings, null)
        journal.recordSkipped(keptCandidate, policy, ErrorCode.NoSavings, null)

        journal.removePath(removedCandidate.volume, removedCandidate.path)

        assertNull(dao.get(journal.key(removedCandidate.volume, removedCandidate.path)))
        assertNotNull(dao.get(journal.key(keptCandidate.volume, keptCandidate.path)))
    }
}
