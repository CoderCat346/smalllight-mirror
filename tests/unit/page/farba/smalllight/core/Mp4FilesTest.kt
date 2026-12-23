package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files

class Mp4FilesTest {

    private val mp4Epoch = 2_082_844_800L

    private fun tempFile(name: String, bytes: ByteArray): File {
        val dir = Files.createTempDirectory("mp4-files-test").toFile()
        dir.deleteOnExit()
        val file = File(dir, name)
        file.writeBytes(bytes)
        file.deleteOnExit()
        return file
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        ByteBuffer.wrap(out)
            .putInt(out.size)
            .put(type.toByteArray(Charsets.US_ASCII))
            .put(payload)
        return out
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }

    private fun ftyp(): ByteArray = box(
        "ftyp",
        ByteBuffer.allocate(12)
            .put("isom".toByteArray(Charsets.US_ASCII))
            .putInt(0)
            .put("mp42".toByteArray(Charsets.US_ASCII))
            .array(),
    )

    private fun mvhdV0(creationUnixSeconds: Long, modificationUnixSeconds: Long): ByteArray {
        val payload = ByteBuffer.allocate(20)
            .put(0) // version
            .put(0).put(0).put(0) // flags
            .putInt((creationUnixSeconds + mp4Epoch).toInt())
            .putInt((modificationUnixSeconds + mp4Epoch).toInt())
            .putInt(1_000)
            .putInt(3_000)
            .array()
        return box("mvhd", payload)
    }

    private fun mvhdV1(creationUnixSeconds: Long, modificationUnixSeconds: Long): ByteArray {
        val payload = ByteBuffer.allocate(48)
            .put(1) // version
            .put(0).put(0).put(0) // flags
            .putLong(creationUnixSeconds + mp4Epoch)
            .putLong(modificationUnixSeconds + mp4Epoch)
            .putInt(1_000)
            .putLong(3_000)
            .putInt(0)
            .putLong(0)
            .array()
        return box("mvhd", payload)
    }

    private val xmpUuid = byteArrayOf(
        0xBE.toByte(), 0x7A, 0xCF.toByte(), 0xCB.toByte(),
        0x97.toByte(), 0xA9.toByte(), 0x42, 0xE8.toByte(),
        0x9C.toByte(), 0x71, 0x99.toByte(), 0x94.toByte(),
        0x91.toByte(), 0xE3.toByte(), 0xAF.toByte(), 0xAC.toByte(),
    )

    private fun xmpBox(xmp: String): ByteArray =
        box("uuid", concat(xmpUuid, xmp.toByteArray(Charsets.UTF_8)))

    @Test
    fun `reads version zero mvhd creation and modification times`() {
        val file = tempFile(
            "v0.mp4",
            concat(ftyp(), box("moov", mvhdV0(1_700_000_000L, 1_700_000_060L))),
        )

        val timestamps = Mp4Files.readMvhdTimestamps(file)

        assertNotNull(timestamps)
        assertEquals(1_700_000_000_000L, timestamps!!.creationMs)
        assertEquals(1_700_000_060_000L, timestamps.modificationMs)
    }

    @Test
    fun `reads version one mvhd and tolerates boxes before moov`() {
        val file = tempFile(
            "v1.mp4",
            concat(
                ftyp(),
                box("free", ByteArray(16)),
                box("moov", concat(box("udta", ByteArray(8)), mvhdV1(1_710_000_000L, 1_710_000_030L))),
            ),
        )

        val timestamps = Mp4Files.readMvhdTimestamps(file)

        assertNotNull(timestamps)
        assertEquals(1_710_000_000_000L, timestamps!!.creationMs)
        assertEquals(1_710_000_030_000L, timestamps.modificationMs)
    }

    @Test
    fun `missing zero or broken timestamps return null`() {
        val zero = tempFile(
            "zero.mp4",
            concat(ftyp(), box("moov", mvhdV0(0L, 0L))),
        )
        val corrupt = tempFile("corrupt.mp4", byteArrayOf(0, 0, 0, 1, 2, 3, 4, 5))
        val missing = File("${tempFile("missing.mp4", ByteArray(0)).parent}/nope.mp4")

        assertNull(Mp4Files.readMvhdTimestamps(zero))
        assertNull(Mp4Files.readMvhdTimestamps(corrupt))
        assertNull(Mp4Files.readMvhdTimestamps(missing))
    }

    @Test
    fun `reads the smalllight marker from a top-level xmp uuid box`() {
        val marker = CompressionMarker.encode(123_456L, Policy.spaceSaver.policyId)
        val file = tempFile(
            "marked.mp4",
            concat(
                ftyp(),
                box("moov", mvhdV0(1_700_000_000L, 1_700_000_000L)),
                xmpBox(CompressionMarker.xmpPacket(marker)),
            ),
        )

        assertEquals(marker, Mp4Files.readXmpMarker(file))
        assertEquals(
            Policy.spaceSaver.policyId,
            CompressionMarker.parse(Mp4Files.readXmpMarker(file))?.policyId,
        )
    }

    @Test
    fun `foreign or missing xmp boxes do not yield a marker`() {
        val foreign = tempFile(
            "foreign.mp4",
            concat(ftyp(), xmpBox("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"/>")),
        )
        val wrongUuid = tempFile(
            "wrong-uuid.mp4",
            concat(
                ftyp(),
                box(
                    "uuid",
                    concat(ByteArray(16) { 0x11 }, "<x smalllight:compressed=\"nope\"/>".toByteArray()),
                ),
            ),
        )
        val noXmp = tempFile("plain.mp4", concat(ftyp(), box("moov", ByteArray(8))))

        assertNull(Mp4Files.readXmpMarker(foreign))
        assertNull(Mp4Files.readXmpMarker(wrongUuid))
        assertNull(Mp4Files.readXmpMarker(noXmp))
        assertNull(Mp4Files.readXmpMarker(File("/nonexistent/path.mp4")))
    }
}
