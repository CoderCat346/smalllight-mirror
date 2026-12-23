package page.farba.smalllight.core

import java.io.File
import java.io.RandomAccessFile

/**
 * Minimal, read-only MP4 box inspection for the metadata we must preserve and
 * the marker we embed (ADR 0003, 0005). It understands only the two boxes the
 * engine writes/reads, so it can stay pure JVM code and never loads media
 * samples into memory.
 */
object Mp4Files {

    /** Seconds from 1904-01-01 (MP4 epoch) to 1970-01-01 (Unix epoch). */
    private const val MP4_TO_UNIX_SECONDS = 2_082_844_800L

    private val XMP_UUID = byteArrayOf(
        0xBE.toByte(), 0x7A, 0xCF.toByte(), 0xCB.toByte(),
        0x97.toByte(), 0xA9.toByte(), 0x42, 0xE8.toByte(),
        0x9C.toByte(), 0x71, 0x99.toByte(), 0x94.toByte(), 0x91.toByte(), 0xE3.toByte(), 0xAF.toByte(), 0xAC.toByte(),
    )

    data class Timestamps(val creationMs: Long, val modificationMs: Long)

    /** Creation/modification stored in the source's `mvhd`, if valid. */
    fun readMvhdTimestamps(file: File): Timestamps? {
        if (!file.isFile) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                var box = readBox(raf, 0L, raf.length()) ?: return@use null
                while (box.type != "moov") {
                    val next = box.end
                    if (next >= raf.length()) return@use null
                    box = readBox(raf, next, raf.length()) ?: return@use null
                }
                findMvhd(raf, box.payloadStart, box.end)
            }
        } catch (_: Exception) {
            null
        }
    }

    /** The `smalllight/v1;…` marker from the top-level XMP UUID box, if any. */
    fun readXmpMarker(file: File): String? {
        if (!file.isFile) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val length = raf.length()
                var offset = 0L
                while (offset + 8 <= length) {
                    val box = readBox(raf, offset, length) ?: return@use null
                    if (box.type == "uuid" && box.size >= 8 + 16 + 8 &&
                        box.size <= 2L * 1024L * 1024L
                    ) {
                        raf.seek(box.payloadStart)
                        val uuid = ByteArray(16)
                        raf.readFully(uuid)
                        if (uuid.contentEquals(XMP_UUID)) {
                            val payloadSize = (box.size - 8 - 16).toInt()
                            val payload = ByteArray(payloadSize)
                            raf.readFully(payload)
                            val xmp = String(payload, Charsets.UTF_8)
                            CompressionMarker.extractFromXmp(xmp)?.let { return@use it }
                        }
                    }
                    if (box.end <= offset) break
                    offset = box.end
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun findMvhd(raf: RandomAccessFile, start: Long, end: Long): Timestamps? {
        var offset = start
        while (offset + 8 <= end) {
            val box = readBox(raf, offset, end) ?: return null
            if (box.type == "mvhd") return parseMvhd(raf, box)
            if (box.end <= offset) return null
            offset = box.end
        }
        return null
    }

    private fun parseMvhd(raf: RandomAccessFile, box: Box): Timestamps? {
        val payload = box.size - box.headerSize
        if (payload < 12) return null
        raf.seek(box.payloadStart)
        val version = raf.readUnsignedByte()
        raf.skipBytes(3) // flags
        val creationSeconds: Long
        val modificationSeconds: Long
        if (version == 1) {
            if (payload < 32) return null
            creationSeconds = raf.readLong()
            modificationSeconds = raf.readLong()
        } else {
            creationSeconds = raf.readInt().toLong() and 0xFFFF_FFFFL
            modificationSeconds = raf.readInt().toLong() and 0xFFFF_FFFFL
        }
        val creationMs = mp4SecondsToMillis(creationSeconds) ?: return null
        val modificationMs = mp4SecondsToMillis(modificationSeconds) ?: creationMs
        return Timestamps(creationMs, modificationMs)
    }

    private fun mp4SecondsToMillis(seconds: Long): Long? {
        if (seconds <= 0L) return null
        val unixSeconds = seconds - MP4_TO_UNIX_SECONDS
        if (unixSeconds <= 0L) return null
        return unixSeconds * 1000L
    }

    private data class Box(
        val type: String,
        val start: Long,
        val size: Long,
        val headerSize: Int,
    ) {
        val payloadStart: Long get() = start + headerSize
        val end: Long get() = start + size
    }

    private fun readBox(raf: RandomAccessFile, start: Long, limit: Long): Box? {
        if (start < 0L || start + 8 > limit) return null
        raf.seek(start)
        val size32 = raf.readInt().toLong() and 0xFFFF_FFFFL
        val typeBytes = ByteArray(4)
        raf.readFully(typeBytes)
        val type = String(typeBytes, Charsets.US_ASCII)
        var size = size32
        var header = 8
        if (size32 == 1L) {
            if (start + 16 > limit) return null
            size = raf.readLong()
            header = 16
        } else if (size32 == 0L) {
            size = limit - start
        }
        if (size < header || start + size > limit) return null
        return Box(type, start, size, header)
    }
}
