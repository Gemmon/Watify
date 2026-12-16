package app.watify.ui.search

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The knock of the tempo slider (D-067), the same shape as on the web. */
class KnockTest {
    private val samples = knock(sampleRate = 44_100, loudness = 0.55)

    private fun peak(from: Int, to: Int) = (from until to).maxOf { abs(samples[it].toInt()) }

    @Test
    fun `it lasts 80 ms`() = assertEquals(3_528, samples.size)

    @Test
    fun `it starts loud and dies away`() {
        val start = peak(0, 441) // the first 10 ms
        assertTrue("loud at first: $start", start > 0.4 * Short.MAX_VALUE)
        assertTrue("never clips", start <= 0.55 * Short.MAX_VALUE + 1)
        assertTrue("almost silent at the end", peak(samples.size - 441, samples.size) < 0.01 * Short.MAX_VALUE)
    }
}
