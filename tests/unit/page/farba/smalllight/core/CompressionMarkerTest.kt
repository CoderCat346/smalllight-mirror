package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionMarkerTest {

    @Test
    fun `encode and parse round trip`() {
        val encoded = CompressionMarker.encode(4_000_000L, "spacesaver:q80:d2560:H264:v1920:b0.09")
        assertEquals("smalllight/v1;4000000;spacesaver:q80:d2560:H264:v1920:b0.09", encoded)

        val parsed = CompressionMarker.parse(encoded)!!
        assertEquals(4_000_000L, parsed.originalBytes)
        assertEquals("spacesaver:q80:d2560:H264:v1920:b0.09", parsed.policyId)
    }

    @Test
    fun `parse rejects foreign or broken values`() {
        assertNull(CompressionMarker.parse(null))
        assertNull(CompressionMarker.parse(""))
        assertNull(CompressionMarker.parse("smalllight/v2;1;a"))
        assertNull(CompressionMarker.parse("smalllight/v1;notanumber;a"))
        assertNull(CompressionMarker.parse("smalllight/v1;123;"))
        assertNull(CompressionMarker.parse("smalllight/v1;123"))
        assertNull(CompressionMarker.parse("hello world"))
    }

    @Test
    fun `matches only the exact policy`() {
        val marker = CompressionMarker.encode(1000, "space:q80")
        assertTrue(CompressionMarker.matchesPolicy(marker, "space:q80"))
        assertFalse(CompressionMarker.matchesPolicy(marker, "super:q60"))
        assertFalse(CompressionMarker.matchesPolicy(null, "space:q80"))
    }

    @Test
    fun `xmp packet carries the marker and extracts back`() {
        val marker = CompressionMarker.encode(123_456L, "space:q80")
        val packet = CompressionMarker.xmpPacket(marker)

        assertTrue(packet.contains("smalllight:compressed=\"$marker\""))
        assertEquals(marker, CompressionMarker.extractFromXmp(packet))
        assertEquals(marker, CompressionMarker.parse(CompressionMarker.extractFromXmp(packet))?.let {
            CompressionMarker.encode(it.originalBytes, it.policyId)
        })
    }

    @Test
    fun `extract tolerates missing, blank or unrelated xmp`() {
        assertNull(CompressionMarker.extractFromXmp(null))
        assertNull(CompressionMarker.extractFromXmp(""))
        assertNull(CompressionMarker.extractFromXmp("<x:xmpmeta><other/></x:xmpmeta>"))
    }

    @Test
    fun `error codes round trip on wire names`() {
        ErrorCode.entries.forEach { code ->
            assertEquals(code, ErrorCode.fromWire(code.wire))
        }
        assertNull(ErrorCode.fromWire("unknown_code"))
    }
}
