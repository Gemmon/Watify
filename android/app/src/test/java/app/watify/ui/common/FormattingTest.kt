package app.watify.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class FormattingTest {

    @Test
    fun `formatDuration below an hour`() {
        assertEquals("0:00", formatDuration(0.0))
        assertEquals("0:05", formatDuration(5.4))
        assertEquals("1:05", formatDuration(65.0))
        assertEquals("1:00", formatDuration(59.5))
    }

    @Test
    fun `formatDuration from an hour`() {
        assertEquals("1:00:00", formatDuration(3600.0))
        assertEquals("1:02:05", formatDuration(3725.0))
    }

    @Test
    fun `formatSize in bytes and KB`() {
        assertEquals("512 B", formatSize(512))
        assertEquals("1023 B", formatSize(1023))
        assertEquals("1 KB", formatSize(1024))
        assertEquals("2 KB", formatSize(1536))
    }

    @Test
    fun `formatSize in MB`() {
        assertEquals("1.0 MB", formatSize(1048576))
        assertEquals("120.5 MB", formatSize(126353408))
    }

    @Test
    fun `formatDate`() {
        assertEquals("1 Jan 1970", formatDate(0, ZoneOffset.UTC))
    }
}
