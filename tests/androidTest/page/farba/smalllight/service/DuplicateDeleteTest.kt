package page.farba.smalllight.service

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
import page.farba.smalllight.DeviceTestSupport
import page.farba.smalllight.TestFixtures
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.DuplicateFinder
import page.farba.smalllight.core.DuplicateScan
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.Policy
import page.farba.smalllight.data.JournalDatabase
import page.farba.smalllight.data.JournalRepository
import page.farba.smalllight.data.MediaStoreReconciler
import java.io.File

@RunWith(AndroidJUnit4::class)
class DuplicateDeleteTest {

    private lateinit var context: Context
    private lateinit var workspace: File
    private lateinit var journal: JournalRepository
    private val cleanupDirs = ArrayList<File>()
    private val policy: Policy
        get() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("dup-delete")
        DeviceTestSupport.requireStorageAccess(context)
        journal = JournalRepository(context)
        clearJournal()
    }

    @After
    fun tearDown() {
        clearJournal()
        for (dir in cleanupDirs) {
            DeviceTestSupport.deleteImageRowsUnder(context, dir.absolutePath + "/")
            DeviceTestSupport.deleteRecursively(dir)
        }
        TestFixtures.deleteRecursively(workspace)
    }

    private fun clearJournal() {
        runBlocking(Dispatchers.IO) {
            JournalDatabase.get(context).clearAllTables()
        }
    }

    private fun dao() = JournalDatabase.get(context).journalDao()

    private fun candidate(
        file: File,
        id: Long,
        mtimeSeconds: Long = file.lastModified() / 1000L,
    ) = MediaCandidate(
        id = id,
        path = file.absolutePath,
        displayName = file.name,
        sizeBytes = file.length(),
        kind = MediaKind.Image,
        mimeType = "image/jpeg",
        dateModifiedSeconds = mtimeSeconds,
        width = 100,
        height = 100,
        durationMs = 0L,
        volume = DeviceTestSupport.storageVolume(),
    )

    private fun relativePathOf(dir: File): String =
        dir.absolutePath.removePrefix(android.os.Environment.getExternalStorageDirectory().absolutePath)
            .trim('/')

    @Test
    fun verifiedDuplicateIsRemovedFromMediaStoreAndDiskAndJournal() {
        val dir = DeviceTestSupport.newSharedDir("dup-delete").also { cleanupDirs += it }
        val bytes = ByteArray(4096) { index -> (index * 17 + 5).toByte() }
        val base = "dup-${System.nanoTime()}"
        val keptRow = DeviceTestSupport.insertImageRow(
            context = context,
            displayName = "$base-keep.jpg",
            relativePath = relativePathOf(dir),
            bytes = bytes,
        )
        val dupRow = DeviceTestSupport.insertImageRow(
            context = context,
            displayName = "$base-dup.jpg",
            relativePath = relativePathOf(dir),
            bytes = bytes,
        )
        val keptFile = File(keptRow.path)
        val dupFile = File(dupRow.path)
        keptFile.setLastModified(1_700_000_000_000L)
        dupFile.setLastModified(1_700_000_100_000L)
        val kept = candidate(keptFile, keptRow.id)
        val dup = candidate(dupFile, dupRow.id)
        val keptHash = TestFixtures.sha256(keptFile)

        runBlocking(Dispatchers.IO) {
            journal.recordSkipped(kept, policy, ErrorCode.NoSavings, null)
            journal.recordSkipped(dup, policy, ErrorCode.NoSavings, null)
        }

        val outcome = runBlocking(Dispatchers.IO) {
            DuplicatePassRunner(
                options = CompressionOptions(removeDuplicates = true, writeDuplicateMap = false),
                journal = journal,
                reconciler = MediaStoreReconciler(context),
                documentsDir = workspace,
                isCancelled = { false },
                waitWhilePaused = { true },
            ).run(listOf(kept, dup))
        }

        assertEquals(setOf(dup.path), outcome.removedPaths)
        assertEquals(1, outcome.total)
        assertEquals(1, outcome.processed)
        assertEquals(1, outcome.duplicatesRemoved)
        assertEquals(dup.sizeBytes, outcome.duplicateBytesFreed)
        assertNull("Verified delete should not warn, was ${outcome.lastWarning}", outcome.lastWarning)
        assertEquals(0, outcome.warnings)
        assertFalse("Duplicate file must be gone", dupFile.exists())
        assertTrue("Kept file must remain", keptFile.isFile)
        assertEquals(keptHash, TestFixtures.sha256(keptFile))
        assertNull("Duplicate MediaStore row must be deleted", DeviceTestSupport.queryImageRowById(context, dupRow.id))
        assertNotNull("Kept MediaStore row must remain", DeviceTestSupport.queryImageRowById(context, keptRow.id))
        assertNull(
            "Journal row for the removed duplicate must be gone",
            runBlocking(Dispatchers.IO) { dao().get(journal.key(dup.volume, dup.path)) },
        )
        assertNotNull(
            "Journal row for the kept copy must remain",
            runBlocking(Dispatchers.IO) { dao().get(journal.key(kept.volume, kept.path)) },
        )
    }

    @Test
    fun staleSizeSkipsDeletionAndKeepsJournalRow() {
        assertStaleDuplicateSkipped("size changed") { _, _, dupFile ->
            dupFile.appendBytes(byteArrayOf(7))
        }
    }

    @Test
    fun staleMtimeSkipsDeletionAndKeepsJournalRow() {
        assertStaleDuplicateSkipped("modified time changed") { _, _, dupFile ->
            dupFile.setLastModified(dupFile.lastModified() - 10_000L)
        }
    }

    @Test
    fun staleHashSkipsDeletionAndKeepsJournalRow() {
        assertStaleDuplicateSkipped("bytes changed") { _, dup, dupFile ->
            val replacement = ByteArray(dup.sizeBytes.toInt()) { index -> index.inv().toByte() }
            dupFile.writeBytes(replacement)
            dupFile.setLastModified(dup.dateModifiedSeconds * 1000L)
        }
    }

    private fun assertStaleDuplicateSkipped(
        expectedFragment: String,
        mutateAfterScan: (kept: MediaCandidate, duplicate: MediaCandidate, dupFile: File) -> Unit,
    ) {
        val bytes = ByteArray(4096) { index -> (index * 29 + 3).toByte() }
        val keptFile = File(workspace, "kept.jpg").apply {
            writeBytes(bytes)
            setLastModified(1_700_000_000_000L)
        }
        val dupFile = File(workspace, "dup.jpg").apply {
            writeBytes(bytes)
            setLastModified(1_700_000_100_000L)
        }
        val kept = candidate(keptFile, 100L)
        val dup = candidate(dupFile, 101L)
        val dupHashBefore = TestFixtures.sha256(dupFile)
        val dupSizeBefore = dupFile.length()

        runBlocking(Dispatchers.IO) {
            journal.recordSkipped(kept, policy, ErrorCode.NoSavings, null)
            journal.recordSkipped(dup, policy, ErrorCode.NoSavings, null)
        }

        val runner = DuplicatePassRunner(
            options = CompressionOptions(removeDuplicates = true, writeDuplicateMap = false),
            journal = journal,
            reconciler = MediaStoreReconciler(context),
            documentsDir = workspace,
            findDuplicates = { candidates, canceled ->
                val scan = DuplicateFinder().find(candidates, isCancelled = canceled)
                assertEquals(1, scan.groups.size)
                mutateAfterScan(kept, dup, dupFile)
                scan
            },
            isCancelled = { false },
            waitWhilePaused = { true },
        )

        val outcome = runBlocking(Dispatchers.IO) { runner.run(listOf(kept, dup)) }

        assertTrue("Nothing may be removed when the check fails", outcome.removedPaths.isEmpty())
        assertEquals(0, outcome.duplicatesRemoved)
        assertEquals(0L, outcome.duplicateBytesFreed)
        assertEquals(1, outcome.warnings)
        assertNotNull(outcome.lastWarning)
        assertTrue(
            "Warning should mention '$expectedFragment', was ${outcome.lastWarning}",
            outcome.lastWarning!!.contains(expectedFragment),
        )
        assertTrue("Duplicate must remain when verification fails", dupFile.isFile)
        assertTrue(keptFile.isFile)
        if (expectedFragment == "size changed") {
            assertTrue("Size must have changed", dupFile.length() != dupSizeBefore)
        } else {
            assertEquals("Size must have stayed the same", dupSizeBefore, dupFile.length())
            if (expectedFragment == "bytes changed") {
                assertTrue("Hash must have changed", dupHashBefore != TestFixtures.sha256(dupFile))
            } else {
                assertEquals("Hash must have stayed the same", dupHashBefore, TestFixtures.sha256(dupFile))
            }
        }
        assertNotNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(dup.volume, dup.path)) })
        assertNotNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(kept.volume, kept.path)) })
    }

    @Test
    fun providerRefusalStillUnlinksFileAndReportsWarning() {
        val bytes = ByteArray(2048) { index -> (index * 13 + 1).toByte() }
        val keptFile = File(workspace, "kept-refusal.jpg").apply {
            writeBytes(bytes)
            setLastModified(1_700_000_000_000L)
        }
        val dupFile = File(workspace, "dup-refusal.jpg").apply {
            writeBytes(bytes)
            setLastModified(1_700_000_100_000L)
        }
        // No MediaStore row exists for this candidate id, so the provider
        // refuses its delete while the file itself is still unlinked.
        val kept = candidate(keptFile, 700_000_001L)
        val dup = candidate(dupFile, 700_000_002L)

        runBlocking(Dispatchers.IO) {
            journal.recordSkipped(kept, policy, ErrorCode.NoSavings, null)
            journal.recordSkipped(dup, policy, ErrorCode.NoSavings, null)
        }

        val outcome = runBlocking(Dispatchers.IO) {
            DuplicatePassRunner(
                options = CompressionOptions(removeDuplicates = true, writeDuplicateMap = false),
                journal = journal,
                reconciler = MediaStoreReconciler(context),
                documentsDir = workspace,
                isCancelled = { false },
                waitWhilePaused = { true },
            ).run(listOf(kept, dup))
        }

        assertEquals(setOf(dup.path), outcome.removedPaths)
        assertEquals(1, outcome.duplicatesRemoved)
        assertFalse(dupFile.exists())
        assertTrue(keptFile.isFile)
        assertEquals(1, outcome.warnings)
        assertNotNull(outcome.lastWarning)
        assertTrue(
            "Expected the provider warning, was ${outcome.lastWarning}",
            outcome.lastWarning!!.contains("MediaStore did not delete", ignoreCase = true),
        )
        assertNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(dup.volume, dup.path)) })
        assertNotNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(kept.volume, kept.path)) })
    }

    @Test
    fun keptCopyRecheckAbortsItsGroup() {
        val bytes = ByteArray(4096) { index -> (index * 11 + 9).toByte() }
        val keptFile = File(workspace, "kept-changed.jpg").apply {
            writeBytes(bytes)
            setLastModified(1_700_000_000_000L)
        }
        val dupFile = File(workspace, "dup-aborted.jpg").apply {
            writeBytes(bytes)
            setLastModified(1_700_000_100_000L)
        }
        val kept = candidate(keptFile, 200L)
        val dup = candidate(dupFile, 201L)

        runBlocking(Dispatchers.IO) {
            journal.recordSkipped(kept, policy, ErrorCode.NoSavings, null)
            journal.recordSkipped(dup, policy, ErrorCode.NoSavings, null)
        }

        val runner = DuplicatePassRunner(
            options = CompressionOptions(removeDuplicates = true, writeDuplicateMap = false),
            journal = journal,
            reconciler = MediaStoreReconciler(context),
            documentsDir = workspace,
            findDuplicates = { candidates, canceled ->
                val scan = DuplicateFinder().find(candidates, isCancelled = canceled)
                assertEquals(1, scan.groups.size)
                // The kept copy changes after the scan; its group must abort.
                keptFile.writeBytes(ByteArray(kept.sizeBytes.toInt()) { index -> index.inv().toByte() })
                keptFile.setLastModified(kept.dateModifiedSeconds * 1000L)
                scan
            },
            isCancelled = { false },
            waitWhilePaused = { true },
        )

        val outcome = runBlocking(Dispatchers.IO) { runner.run(listOf(kept, dup)) }

        assertTrue(outcome.removedPaths.isEmpty())
        assertEquals(0, outcome.duplicatesRemoved)
        assertEquals(0L, outcome.duplicateBytesFreed)
        assertEquals(1, outcome.processed)
        assertEquals(1, outcome.warnings)
        assertTrue(
            "Expected kept-copy warning, was ${outcome.lastWarning}",
            outcome.lastWarning!!.contains("Kept duplicate copy changed", ignoreCase = true),
        )
        assertTrue(dupFile.isFile)
        assertFalse(TestFixtures.sha256(dupFile) == TestFixtures.sha256(keptFile))
        assertNotNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(dup.volume, dup.path)) })
        assertNotNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(kept.volume, kept.path)) })
    }
}
