package app.watify.ui.player

import app.watify.ui.testing.FakeErrorTranslator
import org.junit.Assert.assertEquals
import org.junit.Test

/** The tempo heard at another speed (D-085). */
class PlaybackSpeedTest {
    private val translator = FakeErrorTranslator()

    @Test
    fun `the sheet names the tempo the track plays at`() {
        assertEquals("128 BPM, as recorded", speedTempoLine(128.0, 1f).resolve(translator))
        assertEquals("128 BPM plays at 140.8 BPM", speedTempoLine(128.0, 1.1f).resolve(translator))
        assertEquals("This track has no tempo yet.", speedTempoLine(null, 1.1f).resolve(translator))
    }

    @Test
    fun `the details add the tempo heard only away from 1x`() {
        assertEquals("128 BPM", tempoDetail(128.0, 1f).resolve(translator))
        assertEquals("128 BPM · 64 BPM at 0.50×", tempoDetail(128.0, 0.5f).resolve(translator))
    }
}
