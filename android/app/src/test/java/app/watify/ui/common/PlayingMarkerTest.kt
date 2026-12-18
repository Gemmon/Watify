package app.watify.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayingMarkerTest {
    @Test
    fun `the bars move between a third and the full height and the loop has no jump`() {
        assertEquals(0.35f, playingBarHeight(0f, 0), 0.001f)
        assertEquals(1f, playingBarHeight(0.5f, 0), 0.001f)
        repeat(3) { assertEquals(playingBarHeight(0f, it), playingBarHeight(1f, it), 0.001f) }
    }

    @Test
    fun `bars that stand still are not all the same`() {
        assertEquals(0.8375f, playingBarHeight(0f, 1), 0.001f)
    }
}
