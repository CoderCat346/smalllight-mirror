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
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.Policy
import page.farba.smalllight.data.JournalDatabase
import page.farba.smalllight.data.JournalRepository
import page.farba.smalllight.data.LocalFiles
import page.farba.smalllight.data.MediaStoreReconciler
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class DuplicateMapWriteTest {

    private lateinit var context: Context
    private lateinit var workspace: File
    private lateinit var journal: JournalRepository
    private val policy: Policy
        get() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("dup-map")
        DeviceTestSupport.requireStorageAccess(context)
        journal = JournalRepository(context)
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

    private fun candidate(file: File, id: Long, mtimeSeconds: Long, volume: String) = MediaCandidate(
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
        volume = volume,
    )

    private data class PairFiles(
        val kept: MediaCandidate,
        val dup: MediaCandidate,
        val keptFile: File,
        val dupFile: File,
    )

    private fun createPair(prefix: String, bytes: ByteArray, idBase: Long): PairFiles {
        val volume = DeviceTestSupport.storageVolume()
        val keptTimeMillis = 1_700_000_000_000L
        val dupTimeMillis = 1_700_000_100_000L
        val keptFile = File(workspace, "$prefix-kept.jpg").apply {
            writeBytes(bytes)
            setLastModified(keptTimeMillis)
        }
        val dupFile = File(workspace, "$prefix-dup.jpg").apply {
            writeBytes(bytes)
            setLastModified(dupTimeMillis)
        }
        val kept = candidate(keptFile, idBase, keptTimeMillis / 1000L, volume)
        val dup = candidate(dupFile, idBase + 1, dupTimeMillis / 1000L, volume)
        return PairFiles(kept, dup, keptFile, dupFile)
    }

    private fun recordSkipped(vararg pairs: PairFiles) = runBlocking(Dispatchers.IO) {
        for (pair in pairs) {
            journal.recordSkipped(pair.kept, policy, ErrorCode.NoSavings, null)
            journal.recordSkipped(pair.dup, policy, ErrorCode.NoSavings, null)
        }
    }

    private fun runner(
        documentsDir: File = workspace,
        timestamp: () -> String = { "20261221-120000" },
        isoNow: () -> String = { "2026-12-21T12:00:00+05:30" },
        writeText: ((File, String) -> Unit)? = null,
    ): DuplicatePassRunner {
        val options = CompressionOptions(removeDuplicates = true, writeDuplicateMap = true)
        return if (writeText == null) {
            DuplicatePassRunner(
                options = options,
                journal = journal,
                reconciler = MediaStoreReconciler(context),
                documentsDir = documentsDir,
                timestamp = timestamp,
                isoNow = isoNow,
                isCancelled = { false },
                waitWhilePaused = { true },
            )
        } else {
            DuplicatePassRunner(
                options = options,
                journal = journal,
                reconciler = MediaStoreReconciler(context),
                documentsDir = documentsDir,
                writeText = writeText,
                timestamp = timestamp,
                isoNow = isoNow,
                isCancelled = { false },
                waitWhilePaused = { true },
            )
        }
    }

    @Test
    fun mapListsEveryRemovedPathAndKeptCopyAndSurvivesAtomicWrites() {
        val pair = createPair("map", ByteArray(4096) { index -> (index * 7 + 3).toByte() }, 800_000_001L)
        recordSkipped(pair)

        val outcome = runBlocking(Dispatchers.IO) {
            runner().run(listOf(pair.kept, pair.dup))
        }

        assertEquals(setOf(pair.dup.path), outcome.removedPaths)
        assertEquals(1, outcome.duplicatesRemoved)
        assertFalse(pair.dupFile.exists())
        assertTrue(pair.keptFile.isFile)
        val mapPath = outcome.duplicateMapPath
        assertNotNull("Map path must be reported", mapPath)
        val mapFile = File(mapPath!!)
        assertTrue(mapFile.isFile)
        assertEquals("duplicate-map-20261221-120000.txt", mapFile.name)
        assertTrue(
            "Map should be under the chosen Documents folder, was ${mapFile.parentFile}",
            mapFile.parentFile?.absolutePath == workspace.absolutePath,
        )
        val text = mapFile.readText()
        assertTrue("Map must name the kept copy:\n$text", text.contains("Kept: ${pair.kept.path}"))
        assertTrue("Map must have a Removed block:\n$text", text.contains("Removed:"))
        assertTrue("Map must list the removed path:\n$text", text.contains("  ${pair.dup.path}"))
        assertTrue("Map must report the removed count:\n$text", text.contains("Removed 1 identical copies"))
        assertTrue(
            "No stray temp files may remain next to the map",
            workspace.listFiles()?.none { it.name.endsWith(".tmp") } != false,
        )
        assertNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(pair.dup.volume, pair.dup.path)) })
    }

    private fun dao() = JournalDatabase.get(context).journalDao()

    @Test
    fun preflightFailureRefusesAllDeletionAndReportsWarning() {
        val pair = createPair("preflight", ByteArray(4096) { index -> (index * 5 + 1).toByte() }, 800_000_011L)
        recordSkipped(pair)

        val outcome = runBlocking(Dispatchers.IO) {
            runner(writeText = { _, _ -> throw IOException("disk full") }).run(listOf(pair.kept, pair.dup))
        }

        assertTrue("Nothing may be removed when the map cannot be created", outcome.removedPaths.isEmpty())
        assertEquals(0, outcome.duplicatesRemoved)
        assertEquals(0L, outcome.duplicateBytesFreed)
        assertEquals(0, outcome.processed)
        assertNull(outcome.duplicateMapPath)
        assertEquals(1, outcome.warnings)
        assertTrue(
            "Expected preflight warning, was ${outcome.lastWarning}",
            outcome.lastWarning!!.contains("Could not write the duplicate map"),
        )
        assertTrue(pair.keptFile.isFile)
        assertTrue(pair.dupFile.isFile)
        assertNotNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(pair.dup.volume, pair.dup.path)) })
        assertFalse(
            "Failed preflight must not leave a map",
            workspace.listFiles()?.any { it.name.startsWith("duplicate-map-") } == true,
        )
    }

    @Test
    fun perGroupPlanIsWrittenBeforeDeletion() {
        val pair = createPair("pending", ByteArray(4096) { index -> (index * 9 + 2).toByte() }, 800_000_021L)
        recordSkipped(pair)

        var calls = 0
        var pendingContent: String? = null
        var duplicateExistedAtPending = false
        val outcome = runBlocking(Dispatchers.IO) {
            runner(writeText = { file, text ->
                if (calls == 1) {
                    // Second write: preflight was call 0; the group plan comes
                    // before any unlink happens.
                    pendingContent = text
                    duplicateExistedAtPending = pair.dupFile.exists()
                }
                calls++
                LocalFiles.writeTextAtomic(file, text)
            }).run(listOf(pair.kept, pair.dup))
        }

        assertTrue("Pending plan must be written before the duplicate is deleted", duplicateExistedAtPending)
        assertNotNull(pendingContent)
        val pendingText = pendingContent!!
        assertTrue(pendingText.contains("Kept: ${pair.kept.path}"))
        assertTrue(pendingText.contains("  ${pair.dup.path}"))
        assertTrue("At least preflight, pending, updated and final writes must happen", calls >= 3)
        assertEquals(setOf(pair.dup.path), outcome.removedPaths)
        assertFalse(pair.dupFile.exists())
        val finalText = File(outcome.duplicateMapPath!!).readText()
        assertTrue(finalText.contains("Kept: ${pair.kept.path}"))
        assertTrue(finalText.contains("  ${pair.dup.path}"))
        assertFalse(finalText.contains("No duplicate copies have been removed yet"))
    }

    @Test
    fun mapUpdateFailureStopsFurtherGroupsAfterDeletingFirst() {
        val pairA = createPair("a", ByteArray(4096) { index -> (index * 3 + 1).toByte() }, 800_000_031L)
        val pairB = createPair("b", ByteArray(4096) { index -> (index * 3 + 2).toByte() }, 800_000_041L)
        recordSkipped(pairA, pairB)

        var calls = 0
        val outcome = runBlocking(Dispatchers.IO) {
            runner(writeText = { file, text ->
                val index = calls++
                if (index == 2) throw IOException("map update failed")
                LocalFiles.writeTextAtomic(file, text)
            }).run(listOf(pairA.kept, pairA.dup, pairB.kept, pairB.dup))
        }

        assertEquals("Only the first group's duplicate may be removed", setOf(pairA.dup.path), outcome.removedPaths)
        assertEquals(1, outcome.duplicatesRemoved)
        assertFalse(pairA.dupFile.isFile)
        assertTrue(pairA.keptFile.isFile)
        assertTrue("Second group must be untouched", pairB.dupFile.isFile)
        assertTrue(pairB.keptFile.isFile)
        assertTrue(outcome.warnings >= 1)
        assertTrue(
            "Expected map update warning, was ${outcome.lastWarning}",
            outcome.lastWarning!!.contains("duplicate map", ignoreCase = true),
        )
        assertNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(pairA.dup.volume, pairA.dup.path)) })
        assertNotNull(runBlocking(Dispatchers.IO) { dao().get(journal.key(pairB.dup.volume, pairB.dup.path)) })
        val mapText = File(outcome.duplicateMapPath!!).readText()
        assertTrue("Pending plan for group A should remain on disk:\n$mapText", mapText.contains("  ${pairA.dup.path}"))
        assertFalse("Group B must not be in the map:\n$mapText", mapText.contains(pairB.dup.path))
    }
}
