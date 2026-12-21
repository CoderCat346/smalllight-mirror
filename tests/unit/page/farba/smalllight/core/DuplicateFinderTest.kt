package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DuplicateFinderTest {

    private val dir by lazy { createTempDir("smalllight-duplicates") }
    private val tempDirs = ArrayList<File>()

    private fun createTempDir(prefix: String): File =
        kotlin.io.path.createTempDirectory(prefix).toFile().also { tempDirs += it }

    private fun candidate(
        id: Long,
        file: File,
        modified: Long = 1_700_000_000L,
        volume: String = MediaCandidate.VOLUME_EXTERNAL,
    ) = MediaCandidate(
        id = id,
        path = file.absolutePath,
        displayName = file.name,
        sizeBytes = file.length(),
        kind = MediaKind.Image,
        mimeType = "image/jpeg",
        dateModifiedSeconds = modified,
        width = 100,
        height = 100,
        durationMs = 0,
        volume = volume,
    )

    private fun file(name: String, bytes: ByteArray): File =
        File(dir, name).also { it.writeBytes(bytes) }

    @Test
    fun `identical files form one group and report freed bytes`() {
        val a = file("a.jpg", "same bytes".toByteArray())
        val b = file("b.jpg", "same bytes".toByteArray())
        val c = file("c.jpg", "different!!".toByteArray())

        val scan = DuplicateFinder().find(
            listOf(
                candidate(1, a, modified = 10),
                candidate(2, b, modified = 20),
                candidate(3, c, modified = 5),
            ),
        )

        assertFalse(scan.cancelled)
        assertEquals(1, scan.groups.size)
        val group = scan.groups.single()
        assertEquals(a.absolutePath, group.kept.path)
        assertEquals(listOf(b.absolutePath), group.duplicates.map { it.path })
        assertEquals(1, scan.copies)
        assertEquals(a.length(), scan.bytes)
    }

    @Test
    fun `same size with different middle bytes is not a duplicate`() {
        val a = file("a.bin", ByteArray(64) { 0 })
        val b = File(dir, "b.bin").apply {
            writeBytes(ByteArray(64) { 0 }.also { it[32] = 99 })
        }

        val scan = DuplicateFinder().find(listOf(candidate(1, a), candidate(2, b)))

        assertTrue(scan.groups.isEmpty())
        assertEquals(0, scan.copies)
    }

    @Test
    fun `keeper is oldest modified then shortest path then lexical path`() {
        val shared = "duplicate-payload".toByteArray()
        val old = file("zz-old.jpg", shared)
        val newer = file("a-new.jpg", shared)
        val tieLong = file("longer-name.jpg", shared)
        val tieShort = file("s.jpg", shared)

        val scan = DuplicateFinder().find(
            listOf(
                candidate(1, tieLong, modified = 50),
                candidate(2, newer, modified = 50),
                candidate(3, old, modified = 10),
                candidate(4, tieShort, modified = 50),
            ),
        )

        val group = scan.groups.single()
        assertEquals(old.absolutePath, group.kept.path)
        assertEquals(3, group.duplicates.size)
        assertEquals(
            listOf(tieShort.absolutePath, newer.absolutePath, tieLong.absolutePath),
            group.duplicates.map { it.path },
        )
    }

    @Test
    fun `unknown modified time sorts after known times`() {
        val shared = "payload".toByteArray()
        val known = file("z-known.jpg", shared)
        val unknown = file("a-unknown.jpg", shared)

        val group = DuplicateFinder().find(
            listOf(
                candidate(1, unknown, modified = 0),
                candidate(2, known, modified = 100),
            ),
        ).groups.single()

        assertEquals(known.absolutePath, group.kept.path)
    }

    @Test
    fun `missing and unreadable files are ignored instead of failing the scan`() {
        val a = file("a.jpg", "same".toByteArray())
        val missing = File(dir, "missing.jpg")
        val unreadable = file("bad.jpg", "same".toByteArray())

        val finder = DuplicateFinder { file ->
            if (file.name == "bad.jpg") throw java.io.IOException("boom")
            FileFingerprint.computeFull(file)
        }
        val scan = finder.find(
            listOf(
                candidate(1, a, modified = 1),
                candidate(2, missing, modified = 2),
                candidate(3, unreadable, modified = 3),
            ),
        )

        assertTrue(scan.groups.isEmpty())
    }

    @Test
    fun `cancellation stops before hashing remaining files`() {
        val a = file("a.jpg", "same".toByteArray())
        val b = file("b.jpg", "same".toByteArray())
        var calls = 0

        val scan = DuplicateFinder { file ->
            calls++
            assertTrue(file.name == "a.jpg")
            FileFingerprint.computeFull(file)
        }.find(
            listOf(candidate(1, a, modified = 1), candidate(2, b, modified = 2)),
            isCancelled = { calls >= 1 },
        )

        assertTrue(scan.cancelled)
        assertTrue(scan.groups.isEmpty())
        assertEquals(1, calls)
    }

    @Test
    fun `progress reports only same-size collision candidates`() {
        val a = file("a.jpg", "same".toByteArray())
        val b = file("b.jpg", "same".toByteArray())
        val unique = file("unique.jpg", "unique-size".toByteArray())
        val events = ArrayList<Pair<Int, Int>>()

        DuplicateFinder().find(
            listOf(candidate(1, a), candidate(2, b), candidate(3, unique)),
            onProgress = { checked, total -> events += checked to total },
        )

        assertEquals(listOf(1 to 2, 2 to 2), events)
    }

    @Test
    fun `groups are ordered by most bytes reclaimed`() {
        val bigA = file("big-a.jpg", ByteArray(100) { 1 })
        val bigB = file("big-b.jpg", ByteArray(100) { 1 })
        val smallA = file("small-a.jpg", ByteArray(10) { 2 })
        val smallB = file("small-b.jpg", ByteArray(10) { 2 })

        val scan = DuplicateFinder().find(
            listOf(
                candidate(1, smallA), candidate(2, smallB),
                candidate(3, bigA), candidate(4, bigB),
            ),
        )

        assertEquals(2, scan.groups.size)
        assertEquals(bigA.length(), scan.groups[0].sizeBytes)
        assertEquals(smallA.length(), scan.groups[1].sizeBytes)
    }

    @Test
    fun `zero byte files are ignored`() {
        val a = file("a.jpg", ByteArray(0))
        val b = file("b.jpg", ByteArray(0))

        val scan = DuplicateFinder().find(listOf(candidate(1, a), candidate(2, b)))

        assertTrue(scan.groups.isEmpty())
    }
}
