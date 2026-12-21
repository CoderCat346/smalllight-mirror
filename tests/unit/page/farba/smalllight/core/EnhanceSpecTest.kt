package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnhanceSpecTest {

    @Test
    fun `capped size never upscales and limits the long side`() {
        assertEquals(3000 to 2000, EnhanceSpec.cappedSize(3000, 2000))
        assertEquals(EnhanceSpec.MAX_INPUT_LONG_SIDE to 3072, EnhanceSpec.cappedSize(4096, 3072))
        val (w, h) = EnhanceSpec.cappedSize(8000, 4000)
        assertEquals(EnhanceSpec.MAX_INPUT_LONG_SIDE, w)
        assertEquals(2048, h)
        // Portrait is capped by its height.
        val (pw, ph) = EnhanceSpec.cappedSize(3000, 6000)
        assertEquals(2048, pw)
        assertEquals(EnhanceSpec.MAX_INPUT_LONG_SIDE, ph)
    }

    @Test
    fun `padded size rounds each side up to a multiple of 4`() {
        assertEquals(4 to 4, EnhanceSpec.paddedSize(1, 1))
        assertEquals(512 to 772, EnhanceSpec.paddedSize(512, 769))
        assertEquals(512 to 512, EnhanceSpec.paddedSize(511, 512))
        val (w, h) = EnhanceSpec.paddedSize(4031, 3021)
        assertEquals(0, w % 4)
        assertEquals(0, h % 4)
        assertTrue(w >= 4031 && h >= 3021)
    }

    @Test
    fun `tiles cover the image exactly once`() {
        val width = 1280
        val height = 1024
        val tiles = EnhanceSpec.planTiles(width, height)
        assertEquals(3 * 2, tiles.size)

        val covered = IntArray(width * height)
        for (tile in tiles) {
            for (y in tile.inner.top until tile.inner.bottom) {
                for (x in tile.inner.left until tile.inner.right) {
                    covered[y * width + x]++
                }
            }
        }
        assertTrue(covered.all { it == 1 })
    }

    @Test
    fun `every input window is a multiple of 4, inside the image and contains its inner region`() {
        val width = 1024
        val height = 768
        for (tile in EnhanceSpec.planTiles(width, height)) {
            assertEquals(0, tile.input.width % 4)
            assertEquals(0, tile.input.height % 4)
            assertTrue(tile.input.left >= 0 && tile.input.top >= 0)
            assertTrue(tile.input.right <= width && tile.input.bottom <= height)
            assertTrue(tile.input.left <= tile.inner.left)
            assertTrue(tile.input.top <= tile.inner.top)
            assertTrue(tile.input.right >= tile.inner.right)
            assertTrue(tile.input.bottom >= tile.inner.bottom)
            assertTrue(tile.input.width >= tile.inner.width)
            assertTrue(tile.input.height >= tile.inner.height)
        }
    }

    @Test
    fun `edge tiles keep context only on the side that has neighbours`() {
        val tiles = EnhanceSpec.planTiles(1024, 512)
        assertEquals(2, tiles.size)
        // Top-left tile has no left/top context, but 32 px on the right.
        val first = tiles[0]
        assertEquals(EnhanceSpec.Rect(0, 0, 544, 512), first.input)
        assertEquals(EnhanceSpec.Rect(0, 0, 512, 512), first.inner)
        // Second tile has context on the left only and stops at the image edge.
        val second = tiles[1]
        assertEquals(EnhanceSpec.Rect(480, 0, 544, 512), second.input)
        assertEquals(EnhanceSpec.Rect(512, 0, 512, 512), second.inner)
    }

    @Test
    fun `a tiny image is a single tile`() {
        val tiles = EnhanceSpec.planTiles(4, 4)
        assertEquals(1, tiles.size)
        assertEquals(EnhanceSpec.Rect(0, 0, 4, 4), tiles[0].input)
    }

    @Test
    fun `tile planning rejects dimensions that are not multiples of 4`() {
        val failure = runCatching { EnhanceSpec.planTiles(510, 512) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun `output name never collides and never equals the source`() {
        assertEquals("beach-big-light.jpg", EnhanceSpec.outputFileName("beach.jpg") { false })
        val existing = setOf("beach-big-light.jpg", "beach-big-light-2.jpg")
        assertEquals(
            "beach-big-light-3.jpg",
            EnhanceSpec.outputFileName("beach.jpg") { it in existing },
        )
        assertNotEquals(
            "beach.jpg",
            EnhanceSpec.outputFileName("beach.jpg") { it == "beach-big-light.jpg" },
        )
    }

    @Test
    fun `source names with separators or odd characters are sanitised`() {
        assertEquals("trip 1", EnhanceSpec.sanitizedBase("trip 1.png"))
        assertEquals("photo", EnhanceSpec.sanitizedBase("../../"))
        assertEquals("IMG_0001", EnhanceSpec.sanitizedBase("/storage/DCIM/IMG_0001.jpg"))
        assertTrue(EnhanceSpec.sanitizedBase("a".repeat(500)).length <= 80)
    }
}
