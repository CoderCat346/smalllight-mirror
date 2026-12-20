package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class FileFingerprintTest {

    private fun withTemp(block: (File) -> Unit) {
        val file = File.createTempFile("smalllight-fingerprint", ".bin")
        try {
            block(file)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `same small content has the same fingerprint`() {
        withTemp { a ->
            a.writeBytes("hello small light".toByteArray())
            withTemp { b ->
                b.writeBytes("hello small light".toByteArray())
                assertEquals(FileFingerprint.compute(a), FileFingerprint.compute(b))
            }
        }
    }

    @Test
    fun `fingerprint starts with the file size`() {
        withTemp { file ->
            file.writeBytes(ByteArray(1234) { 7 })
            val fingerprint = FileFingerprint.compute(file)

            assertTrue(fingerprint.startsWith("1234:"))
            assertEquals(64, fingerprint.substringAfter(':').length)
        }
    }

    @Test
    fun `different small content differs`() {
        withTemp { a ->
            a.writeBytes("aaaa".toByteArray())
            withTemp { b ->
                b.writeBytes("bbbb".toByteArray())
                assertNotEquals(FileFingerprint.compute(a), FileFingerprint.compute(b))
            }
        }
    }

    @Test
    fun `large files are sampled at head and tail`() {
        val size = 5L * 1024L * 1024L
        withTemp { a ->
            withTemp { b ->
                RandomAccessFile(a, "rw").use { raf ->
                    raf.setLength(size)
                    raf.seek(0); raf.write("HEAD".toByteArray())
                    raf.seek(size - 4); raf.write("TAIL".toByteArray())
                }
                RandomAccessFile(b, "rw").use { raf ->
                    raf.setLength(size)
                    raf.seek(0); raf.write("HEAD".toByteArray())
                    raf.seek(size - 4); raf.write("tAiL".toByteArray())
                }

                val first = FileFingerprint.compute(a)
                val second = FileFingerprint.compute(b)
                assertEquals(size, a.length())
                assertNotEquals(first, second)
                assertTrue(first.startsWith("$size:"))
            }
        }
    }

    @Test
    fun `changes in the middle of a large file are outside the sample`() {
        val size = 5L * 1024L * 1024L
        withTemp { a ->
            withTemp { b ->
                RandomAccessFile(a, "rw").use { it.setLength(size) }
                RandomAccessFile(b, "rw").use {
                    it.setLength(size)
                    it.seek(2L * 1024L * 1024L)
                    it.write(byteArrayOf(1, 2, 3))
                }

                // Documented trade-off (ADR 0003): middle bytes are not part of identity.
                assertEquals(FileFingerprint.compute(a), FileFingerprint.compute(b))
            }
        }
    }
}
