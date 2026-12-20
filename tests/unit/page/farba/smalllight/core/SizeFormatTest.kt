package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SizeFormatTest {

    @Test
    fun `zero and negative values read as zero`() {
        assertEquals("0 B", SizeFormat.format(0))
        assertEquals("0 B", SizeFormat.format(-42))
    }

    @Test
    fun `bytes below one kilobyte stay in bytes`() {
        assertEquals("1 B", SizeFormat.format(1))
        assertEquals("1023 B", SizeFormat.format(1023))
    }

    @Test
    fun `kilobytes use one decimal below ten`() {
        assertEquals("1.0 KB", SizeFormat.format(1024))
        assertEquals("1.5 KB", SizeFormat.format(1536))
        assertEquals("9.5 KB", SizeFormat.format(9728))
    }

    @Test
    fun `values ten and above drop the decimal`() {
        assertEquals("10 KB", SizeFormat.format(10 * 1024L))
        assertEquals("512 MB", SizeFormat.format(512L * 1024 * 1024))
    }

    @Test
    fun `unit advances at each 1024 boundary`() {
        assertEquals("1.0 MB", SizeFormat.format(1024L * 1024))
        assertEquals("1.0 GB", SizeFormat.format(1024L * 1024 * 1024))
        assertEquals("1.0 TB", SizeFormat.format(1024L * 1024 * 1024 * 1024))
    }

    @Test
    fun `large values keep the point when under ten`() {
        assertEquals("4.2 GB", SizeFormat.format((4.2 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun `decimal point is not localised`() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("1.5 KB", SizeFormat.format(1536))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }
}
