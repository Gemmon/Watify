package app.watify.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** The tempo heard at another speed (D-083). */
class PlaybackSpeedTest {
    @Test
    fun `the sheet names the tempo the track plays at`() {
        assertEquals("128 BPM, as recorded", speedTempoLine(128.0, 1f))
        assertEquals("128 BPM plays at 140.8 BPM", speedTempoLine(128.0, 1.1f))
        assertEquals("This track has no tempo yet.", speedTempoLine(null, 1.1f))
    }

    @Test
    fun `the details add the tempo heard only away from 1x`() {
        assertEquals("128 BPM", tempoDetail(128.0, 1f))
        assertEquals("128 BPM · 64 BPM at 0.50×", tempoDetail(128.0, 0.5f))
    }
}
