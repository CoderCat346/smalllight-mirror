package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySnapshotTest {

    private fun candidate(
        id: Long,
        sizeBytes: Long = 1_000_000,
        modified: Long = 1_700_000_000,
        kind: MediaKind = MediaKind.Image,
        volume: String = MediaCandidate.VOLUME_EXTERNAL,
    ) = MediaCandidate(
        id = id,
        path = "/storage/emulated/0/file$id",
        displayName = "file$id",
        sizeBytes = sizeBytes,
        kind = kind,
        mimeType = "application/octet-stream",
        dateModifiedSeconds = modified,
        width = 0,
        height = 0,
        durationMs = 0,
        volume = volume,
    )

    @Test
    fun `empty snapshot is empty`() {
        val snapshot = LibrarySnapshot.from(emptyList())

        assertEquals(0, snapshot.size)
        assertEquals(0L, snapshot.totalBytes)
        assertFalse(snapshot.deltaFrom(LibrarySnapshot.EMPTY).hasChanges)
    }

    @Test
    fun `entries are stored sorted by volume then id regardless of input order`() {
        val snapshot = LibrarySnapshot.from(
            listOf(
                candidate(30, sizeBytes = 300, modified = 3, kind = MediaKind.Video),
                candidate(10, sizeBytes = 100, modified = 1, kind = MediaKind.Image),
                candidate(20, sizeBytes = 200, modified = 2, kind = MediaKind.Pdf),
                candidate(5, sizeBytes = 50, modified = 4, volume = "1234-5678"),
            ),
        )

        assertEquals(4, snapshot.size)
        assertEquals(650L, snapshot.totalBytes)
        // SD card volume sorts before "external".
        assertEquals(listOf(5L, 10L, 20L, 30L), (0 until snapshot.size).map { snapshot.entryAt(it).id })
        assertEquals("1234-5678", snapshot.entryAt(0).volume)
        assertEquals(MediaKind.Pdf, snapshot.entryAt(2).kind)
        assertEquals(MediaKind.Video, snapshot.entryAt(3).kind)
    }

    @Test
    fun `identical libraries have no changes`() {
        val library = listOf(candidate(1), candidate(2), candidate(3))
        val first = LibrarySnapshot.from(library)
        val second = LibrarySnapshot.from(library)

        val delta = second.deltaFrom(first)

        assertFalse(delta.hasChanges)
        assertEquals(3, delta.unchanged)
        assertTrue(delta.addedOrChangedKeys.isEmpty())
        assertTrue(delta.removedKeys.isEmpty())
    }

    @Test
    fun `changed size, mtime or kind marks the row as changed`() {
        val before = LibrarySnapshot.from(listOf(candidate(1), candidate(2), candidate(3)))

        val after = LibrarySnapshot.from(
            listOf(
                candidate(1, sizeBytes = 2_000_000), // size changed
                candidate(2, modified = 1_700_000_001), // mtime changed
                candidate(3, kind = MediaKind.Video), // kind changed
            ),
        )

        val delta = after.deltaFrom(before)

        assertTrue(delta.hasChanges)
        assertEquals(setOf("external:1", "external:2", "external:3"), delta.addedOrChangedKeys)
        assertTrue(delta.removedKeys.isEmpty())
        assertEquals(0, delta.unchanged)
    }

    @Test
    fun `added and removed files are reported separately`() {
        val before = LibrarySnapshot.from(listOf(candidate(1), candidate(2), candidate(5)))
        val after = LibrarySnapshot.from(listOf(candidate(1), candidate(2), candidate(3), candidate(4)))

        val delta = after.deltaFrom(before)

        assertEquals(setOf("external:3", "external:4"), delta.addedOrChangedKeys)
        assertEquals(setOf("external:5"), delta.removedKeys)
        assertEquals(2, delta.unchanged)
        assertTrue(delta.hasChanges)
    }

    @Test
    fun `same row id on two volumes is two different files`() {
        val before = LibrarySnapshot.from(listOf(candidate(7, volume = "external")))
        val after = LibrarySnapshot.from(
            listOf(
                candidate(7, volume = "external"),
                candidate(7, volume = "1234-5678", kind = MediaKind.Video),
            ),
        )

        val delta = after.deltaFrom(before)

        assertTrue(delta.hasChanges)
        assertEquals(setOf("1234-5678:7"), delta.addedOrChangedKeys)
        assertTrue(delta.removedKeys.isEmpty())
        assertEquals(1, delta.unchanged)
    }

    @Test
    fun `moving a row between volumes shows as remove plus add`() {
        val before = LibrarySnapshot.from(listOf(candidate(7, volume = "external")))
        val after = LibrarySnapshot.from(listOf(candidate(7, volume = "1234-5678")))

        val delta = after.deltaFrom(before)

        assertEquals(setOf("1234-5678:7"), delta.addedOrChangedKeys)
        assertEquals(setOf("external:7"), delta.removedKeys)
    }

    @Test
    fun `first scan against empty reports everything as added`() {
        val snapshot = LibrarySnapshot.from(listOf(candidate(7), candidate(8)))

        val delta = snapshot.deltaFrom(LibrarySnapshot.EMPTY)

        assertEquals(setOf("external:7", "external:8"), delta.addedOrChangedKeys)
        assertTrue(delta.removedKeys.isEmpty())
        assertEquals(0, delta.unchanged)
    }

    @Test
    fun `scan of an emptied library reports removals only`() {
        val before = LibrarySnapshot.from(listOf(candidate(7), candidate(8)))

        val delta = LibrarySnapshot.from(emptyList()).deltaFrom(before)

        assertTrue(delta.addedOrChangedKeys.isEmpty())
        assertEquals(setOf("external:7", "external:8"), delta.removedKeys)
        assertTrue(delta.hasChanges)
    }
}
