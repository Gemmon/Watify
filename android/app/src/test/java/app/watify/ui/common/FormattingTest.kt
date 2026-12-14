package app.watify.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

/** FMT1–FMT5 w docs/mobile-spec.md. */
class FormattingTest {

    @Test
    fun `FMT1 formatDuration ponizej godziny`() {
        assertEquals("0:00", formatDuration(0.0))
        assertEquals("0:05", formatDuration(5.4))
        assertEquals("1:05", formatDuration(65.0))
        assertEquals("1:00", formatDuration(59.5))
    }

    @Test
    fun `FMT2 formatDuration od godziny`() {
        assertEquals("1:00:00", formatDuration(3600.0))
        assertEquals("1:02:05", formatDuration(3725.0))
    }

    @Test
    fun `FMT3 formatSize w bajtach i KB`() {
        assertEquals("512 B", formatSize(512))
        assertEquals("1023 B", formatSize(1023))
        assertEquals("1 KB", formatSize(1024))
        assertEquals("2 KB", formatSize(1536))
    }

    @Test
    fun `FMT4 formatSize w MB z przecinkiem dziesiętnym`() {
        assertEquals("1,0 MB", formatSize(1048576))
        assertEquals("120,5 MB", formatSize(126353408))
    }

    @Test
    fun `FMT5 formatDate w UTC`() {
        assertEquals("01.01.1970, 00:00", formatDate(0, ZoneOffset.UTC))
    }
}
