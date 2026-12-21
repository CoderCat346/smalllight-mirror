package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateMapTest {

    @Test
    fun `file name uses the timestamp`() {
        assertEquals(
            "duplicate-map-20261221-143005.txt",
            DuplicateMap.fileName("20261221-143005"),
        )
    }

    @Test
    fun `map lists kept and removed paths and totals`() {
        val text = DuplicateMap.render(
            entries = listOf(
                DuplicateMapEntry(
                    keptPath = "/storage/emulated/0/DCIM/a.jpg",
                    removedPaths = listOf(
                        "/storage/emulated/0/Pictures/a-copy.jpg",
                        "/storage/emulated/0/Downloads/a.jpg",
                    ),
                    sizeBytes = 1000,
                    hash = "1000:abcd",
                ),
            ),
            generatedAt = "2026-12-21T14:30:05Z",
        )

        assertTrue(text.contains("Generated: 2026-12-21T14:30:05Z"))
        assertTrue(text.contains("Removed 2 identical copies, freeing 2000 bytes."))
        assertTrue(text.contains("Kept: /storage/emulated/0/DCIM/a.jpg"))
        assertTrue(text.contains("Removed:"))
        assertTrue(text.contains("  /storage/emulated/0/Pictures/a-copy.jpg"))
        assertTrue(text.contains("  /storage/emulated/0/Downloads/a.jpg"))
        assertTrue(text.contains("Identity: 1000:abcd"))
    }

    @Test
    fun `map writes a readable empty state`() {
        val text = DuplicateMap.render(
            entries = emptyList(),
            generatedAt = "2026-12-21T14:30:05Z",
        )
        assertTrue(text.contains("No duplicate copies have been removed yet."))
    }

    @Test
    fun `newlines in paths are neutralised so the block layout stays intact`() {
        val text = DuplicateMap.render(
            entries = listOf(
                DuplicateMapEntry(
                    keptPath = "/tmp/a\nKept: /tmp/evil",
                    removedPaths = listOf("/tmp/b\r\nRemoved:"),
                    sizeBytes = 1,
                ),
            ),
            generatedAt = "now",
        )
        val lines = text.lines()
        assertEquals(1, lines.count { it.startsWith("Kept:") })
        assertEquals(1, lines.count { it == "Removed:" })
    }
}
