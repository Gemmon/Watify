package app.watify.ui.common

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** The numbers of D-084, shortened as the web does in rows and in full on the track screen. */
class TrackCountsFormatTest {
    private val en = Locale.US
    private val pl = Locale.forLanguageTag("pl-PL")

    @Test
    fun `a small count is shown as it is, also zero`() {
        assertEquals("0", formatCount(0, compact = true, locale = en))
        assertEquals("999", formatCount(999, compact = true, locale = en))
    }

    @Test
    fun `thousands and millions are shortened with one decimal`() {
        assertEquals("1k", formatCount(1000, compact = true, locale = en))
        assertEquals("1.2k", formatCount(1234, compact = true, locale = en))
        assertEquals("12.3k", formatCount(12_345, compact = true, locale = en))
        assertEquals("1M", formatCount(999_950, compact = true, locale = en))
        assertEquals("3.4M", formatCount(3_400_000, compact = true, locale = en))
    }

    @Test
    fun `the decimal mark follows the language`() {
        assertEquals("1,2k", formatCount(1234, compact = true, locale = pl))
    }

    @Test
    fun `the full number has the thousands separated`() {
        assertEquals("1,234,567", formatCount(1_234_567, locale = en))
        assertEquals("42", formatCount(42, locale = en))
    }

    @Test
    fun `a negative count is shown as zero`() {
        assertEquals("0", formatCount(-3, locale = en))
    }
}
