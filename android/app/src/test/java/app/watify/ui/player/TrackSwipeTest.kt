package app.watify.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Rule P7 of docs/mobile/android-contract.md: which track a swipe leads to. */
class TrackSwipeTest {

    private fun swipe(drag: Float, velocity: Float = 0f, canPrevious: Boolean = true, canNext: Boolean = true) =
        trackSwipe(drag, velocity, distanceThresholdPx = 100f, velocityThresholdPx = 1000f, canPrevious, canNext)

    @Test
    fun `a long swipe left is next and right is previous`() {
        assertEquals(TrackSwipe.Next, swipe(-100f))
        assertEquals(TrackSwipe.Previous, swipe(100f))
    }

    @Test
    fun `a short slow swipe changes nothing`() {
        assertNull(swipe(-99f, velocity = -999f))
        assertNull(swipe(99f, velocity = 999f))
        assertNull(swipe(0f))
    }

    @Test
    fun `a short quick fling counts`() {
        assertEquals(TrackSwipe.Next, swipe(-20f, velocity = -1000f))
        assertEquals(TrackSwipe.Previous, swipe(20f, velocity = 1000f))
    }

    @Test
    fun `flinging back takes the swipe back`() {
        assertNull(swipe(-150f, velocity = 1000f))
        assertNull(swipe(150f, velocity = -1000f))
    }

    @Test
    fun `nothing happens where there is no track`() {
        assertNull(swipe(-150f, canNext = false))
        assertNull(swipe(150f, canPrevious = false))
        assertEquals(TrackSwipe.Previous, swipe(150f, canNext = false))
    }

    @Test
    fun `the content follows the finger and resists where there is no track`() {
        assertEquals(-50f, swipeOffset(-50f, canPrevious = false, canNext = true), 0f)
        assertEquals(-10f, swipeOffset(-50f, canPrevious = true, canNext = false), 0.001f)
        assertEquals(10f, swipeOffset(50f, canPrevious = false, canNext = true), 0.001f)
    }

    @Test
    fun `swiping up opens the player once per gesture`() {
        var opened = 0
        val gesture = SwipeUp(thresholdPx = 50f) { opened++ }
        gesture.start()
        gesture.move(-49f)
        gesture.move(40f)
        assertEquals(0, opened)
        gesture.move(-60f)
        gesture.move(-60f)
        assertEquals(1, opened)
        gesture.start()
        gesture.move(80f)
        assertEquals(1, opened)
    }
}
