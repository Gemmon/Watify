package app.watify.data.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeaksParsingTest {
    @Test
    fun `only a list of numbers is a waveform`() {
        assertEquals(listOf(0f, 0.5f, 1f), parsePeaks("[0, 0.5, 1]"))
        assertNull(parsePeaks("no json"))
        assertNull(parsePeaks("""{"peaks":"none"}"""))
        assertNull(parsePeaks("""["a"]"""))
    }

    @Test
    fun `a bar is as high as the loudest peak in its slice`() {
        val bars = barHeights(listOf(0.1f, 0.9f, 0.3f, 0.5f), 2)
        assertEquals(2, bars.size)
        assertEquals(0.9f, bars[0], 0.001f)
        assertEquals(0.5f, bars[1], 0.001f)
    }

    @Test
    fun `there is one value for each bar and never quite zero`() {
        assertEquals(10, barHeights(listOf(0.2f, 0.4f, 0.6f), 10).size)
        assertTrue(barHeights(List(20) { 0f }, 5).all { it > 0f })
    }
}
