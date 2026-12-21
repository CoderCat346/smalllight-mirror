package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PathPolicyTest {

    @Test
    fun `app-private and temp paths are excluded`() {
        assertTrue(PathPolicy.isExcluded("/storage/emulated/0/Android/data/com.example/files/a.jpg"))
        assertTrue(PathPolicy.isExcluded("/storage/emulated/0/Android/obb/com.example/b.mp4"))
        assertTrue(PathPolicy.isExcluded("/storage/emulated/0/DCIM/.photo.jpg.smalllight.tmp"))
    }

    @Test
    fun `normal media paths are not excluded`() {
        assertFalse(PathPolicy.isExcluded("/storage/emulated/0/DCIM/Camera/photo.jpg"))
        assertFalse(PathPolicy.isExcluded("/storage/1234-5678/Documents/scan.pdf"))
        assertFalse(PathPolicy.isExcluded("/storage/emulated/0/Android/media/com.example/a.jpg"))
    }

    @Test
    fun `temp file lives in the same directory and is hidden`() {
        assertEquals(
            "/storage/emulated/0/DCIM/Camera/.photo.jpg.smalllight.tmp",
            PathPolicy.tempPathFor("/storage/emulated/0/DCIM/Camera/photo.jpg"),
        )
        assertEquals(
            "/storage/emulated/0/.clip.mp4.smalllight.tmp",
            PathPolicy.tempPathFor("/storage/emulated/0/clip.mp4"),
        )
    }

    @Test
    fun `temp path of a bare name is hidden`() {
        assertEquals(".photo.jpg.smalllight.tmp", PathPolicy.tempPathFor("photo.jpg"))
    }

    @Test
    fun `path parts are split on the last slash`() {
        assertEquals("/storage/emulated/0/DCIM", PathPolicy.directoryOf("/storage/emulated/0/DCIM/photo.jpg"))
        assertEquals("photo.jpg", PathPolicy.fileNameOf("/storage/emulated/0/DCIM/photo.jpg"))
        assertEquals("photo.jpg", PathPolicy.fileNameOf("photo.jpg"))
    }

    @Test
    fun `image target path swaps to webp and avoids collisions`() {
        val source = "/storage/emulated/0/DCIM/photo.jpg"
        val existing = mutableSetOf<String>()

        assertEquals("/storage/emulated/0/DCIM/photo.webp", PathPolicy.targetPathForImage(source) { it in existing })

        existing += "/storage/emulated/0/DCIM/photo.webp"
        assertEquals("/storage/emulated/0/DCIM/photo-1.webp", PathPolicy.targetPathForImage(source) { it in existing })

        existing += "/storage/emulated/0/DCIM/photo-1.webp"
        assertEquals("/storage/emulated/0/DCIM/photo-2.webp", PathPolicy.targetPathForImage(source) { it in existing })
    }

    @Test
    fun `webp source targets itself even though it exists`() {
        val source = "/storage/emulated/0/DCIM/photo.webp"
        assertEquals(
            source,
            PathPolicy.targetPathForImage(source) { it == source },
        )
    }

    @Test
    fun `target path without directory stays relative`() {
        val source = "photo.jpg"
        assertEquals("photo.webp", PathPolicy.targetPathForImage(source) { false })
        assertEquals("photo-1.webp", PathPolicy.targetPathForImage(source) { it == "photo.webp" })
    }

    @Test
    fun `extension replacement keeps directories and handles dots`() {
        assertEquals(
            "/storage/emulated/0/DCIM/photo.webp",
            PathPolicy.replaceExtension("/storage/emulated/0/DCIM/photo.jpg", "webp"),
        )
        assertEquals(
            "/storage/emulated/0/DCIM/IMG.2026.01.webp",
            PathPolicy.replaceExtension("/storage/emulated/0/DCIM/IMG.2026.01.png", "webp"),
        )
        assertEquals(
            "/storage/emulated/0/DCIM/noext.webp",
            PathPolicy.replaceExtension("/storage/emulated/0/DCIM/noext", "webp"),
        )
        assertEquals(
            "/dir.with.dot/.hidden.webp",
            PathPolicy.replaceExtension("/dir.with.dot/.hidden", "webp"),
        )
    }
}
