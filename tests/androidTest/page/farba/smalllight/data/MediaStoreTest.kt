package page.farba.smalllight.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import java.io.File

@RunWith(AndroidJUnit4::class)
class MediaStoreTest {

    private lateinit var context: Context
    private lateinit var workspace: File
    private val cleanupDirs = ArrayList<File>()
    private val volume = DeviceTestSupport.storageVolume()

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("mediastore")
        DeviceTestSupport.requireStorageAccess(context)
    }

    @After
    fun tearDown() {
        for (dir in cleanupDirs) {
            DeviceTestSupport.deleteImageRowsUnder(context, dir.absolutePath + "/")
            DeviceTestSupport.deleteRecursively(dir)
        }
        DeviceTestSupport.deleteRecursively(workspace)
    }

    private fun newPicturesDir(label: String): File =
        DeviceTestSupport.newSharedDir(label).also { cleanupDirs += it }

    private fun relativePathOf(dir: File): String {
        val root = Environment.getExternalStorageDirectory().absolutePath
        return dir.absolutePath.removePrefix(root).trim('/')
    }

    @Test
    fun samePathRowIsUpdatedInPlaceAndPendingToggled() {
        val dir = newPicturesDir("inplace")
        val source = TestFixtures.copyAsset("photo-portrait.jpg", workspace)
        val inserted = DeviceTestSupport.insertImageRow(
            context = context,
            displayName = "inplace-${System.nanoTime()}.webp",
            relativePath = relativePathOf(dir),
            bytes = source.readBytes(),
            mimeType = "image/webp",
            dateTaken = 1_650_000_123_456L,
            dateAdded = 1_650_000_000L,
        )
        val path = inserted.path
        assertTrue("Inserted file should exist at $path", File(path).isFile)
        val originalDateTaken = inserted.dateTaken
        val originalDateAdded = inserted.dateAdded
        val originalId = inserted.id

        val reconciler = MediaStoreReconciler(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            reconciler.markPending(volume, originalId, true)
            assertEquals(
                1,
                DeviceTestSupport.queryImageRowById(context, originalId)?.isPending,
            )
            reconciler.markPending(volume, originalId, false)
            assertEquals(
                0,
                DeviceTestSupport.queryImageRowById(context, originalId)?.isPending,
            )
        }

        val outputBytes = 123_456L
        val modified = 1_700_000_123L
        val result = reconciler.reconcile(
            volume = volume,
            candidateId = originalId,
            sourcePath = path,
            targetPath = path,
            outputBytes = outputBytes,
            width = 800,
            height = 600,
            modifiedSeconds = modified,
        )

        assertTrue("Expected in-place update, warning=${result.warning}", result.updated)
        assertNull(result.warning)
        val updated = DeviceTestSupport.queryImageRowById(context, originalId)
        assertNotNull("Row id must stay the same for a same-path update", updated)
        assertEquals(path, updated!!.path)
        assertEquals(outputBytes, updated.size)
        assertEquals(modified, updated.dateModified)
        assertEquals("image/webp", updated.mimeType)
        assertEquals(800, updated.width)
        assertEquals(600, updated.height)
        assertEquals(originalDateTaken, updated.dateTaken)
        assertEquals(originalDateAdded, updated.dateAdded)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertEquals(0, updated.isPending)
        }
    }

    @Test
    fun extensionChangeInsertsNewRowPreservingCaptureDatesAndDeletesOldRow() {
        val dir = newPicturesDir("rename")
        val source = TestFixtures.copyAsset("photo-wide.jpg", workspace)
        val base = "rename-${System.nanoTime()}"
        val inserted = DeviceTestSupport.insertImageRow(
            context = context,
            displayName = "$base.jpg",
            relativePath = relativePathOf(dir),
            bytes = source.readBytes(),
            mimeType = "image/jpeg",
            dateTaken = 1_640_000_555_000L,
            dateAdded = 1_640_000_500L,
        )
        val oldPath = inserted.path
        val target = File(dir, "$base.webp")
        val oldTaken = inserted.dateTaken
        val oldAdded = inserted.dateAdded
        val modified = 1_700_000_777L

        val result = MediaStoreReconciler(context).reconcile(
            volume = volume,
            candidateId = inserted.id,
            sourcePath = oldPath,
            targetPath = target.absolutePath,
            outputBytes = 222_222L,
            width = 1600,
            height = 1200,
            modifiedSeconds = modified,
        )

        assertTrue("Expected new row insert, warning=${result.warning}", result.updated)
        assertNull(result.warning)
        assertNull(
            "Old extension row must be deleted",
            DeviceTestSupport.queryImageRowById(context, inserted.id),
        )
        val newRow = DeviceTestSupport.findImageRowByPath(context, target.absolutePath)
        assertNotNull("New .webp row should point at ${target.absolutePath}", newRow)
        assertFalse(newRow!!.id == inserted.id)
        assertEquals(target.name, newRow.displayName)
        assertEquals("image/webp", newRow.mimeType)
        assertEquals(222_222L, newRow.size)
        assertEquals(1600, newRow.width)
        assertEquals(1200, newRow.height)
        assertEquals(modified, newRow.dateModified)
        assertEquals(oldTaken, newRow.dateTaken)
        assertEquals(oldAdded, newRow.dateAdded)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertEquals(0, newRow.isPending)
        }
    }

    @Test
    fun missingRowFallsBackToScannerWithWarning() {
        val dir = newPicturesDir("missing")
        val file = File(dir, "orphan-${System.nanoTime()}.webp")
        file.writeBytes(ByteArray(2048) { it.toByte() })
        // Ensure no row exists for this exact path before reconciling.
        DeviceTestSupport.findImageRowByPath(context, file.absolutePath)?.let {
            DeviceTestSupport.deleteImageRow(context, it.uri)
        }

        val result = MediaStoreReconciler(context).reconcile(
            volume = volume,
            candidateId = null,
            sourcePath = file.absolutePath,
            targetPath = file.absolutePath,
            outputBytes = file.length(),
            width = 640,
            height = 480,
            modifiedSeconds = file.lastModified() / 1000L,
        )

        assertFalse("Missing row must not report an in-place update", result.updated)
        assertNotNull("Fallback must surface a warning", result.warning)
        assertTrue(
            "Warning should mention the scanner, was: ${result.warning}",
            result.warning!!.contains("scanner", ignoreCase = true),
        )
        assertTrue(file.isFile)
    }
}
