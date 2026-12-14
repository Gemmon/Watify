package app.watify.ui.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** NF1–NF6 w docs/mobile-spec.md (etap 7) — śledzenie bieżącego utworu przez ekran odtwarzacza. */
class NowPlayingFollowTest {

    @Test
    fun `NF1 followStart gdy trasa jest biezacym utworem sledzi`() {
        assertEquals(FollowState("r1", true), followStart("r1", "r1"))
    }

    @Test
    fun `NF1 followStart gdy biezacy jest inny nie sledzi`() {
        assertEquals(FollowState("r1", false), followStart("r1", "r2"))
    }

    @Test
    fun `NF1 followStart bez biezacego nie sledzi`() {
        assertEquals(FollowState("r1", false), followStart("r1", null))
    }

    @Test
    fun `NF2 po Play pokazywane nagranie staje sie biezace i ekran zaczyna sledzic`() {
        assertEquals(FollowState("r1", true), followUpdate(FollowState("r1", false), "r1"))
    }

    @Test
    fun `NF3 sledzacy ekran przechodzi na nowy biezacy`() {
        assertEquals(FollowState("r2", true), followUpdate(FollowState("r1", true), "r2"))
    }

    @Test
    fun `NF3 kolejne zmiany biezacego sa sledzone`() {
        val s1 = followUpdate(FollowState("r1", true), "r2")
        val s2 = followUpdate(s1, "r3")
        assertEquals(FollowState("r3", true), s2)
    }

    @Test
    fun `NF4 wyczyszczona kolejka przerywa sledzenie bez zmiany shownId`() {
        assertEquals(FollowState("r1", false), followUpdate(FollowState("r1", true), null))
    }

    @Test
    fun `NF4 po przerwaniu sledzenia inny biezacy nie zmienia ekranu`() {
        // Złożenie NF4 i NF5: po wyczyszczeniu kolejki ekran nie przeskakuje na nowo zagrany inny utwór.
        val stopped = followUpdate(FollowState("r1", true), null)
        assertEquals(FollowState("r1", false), followUpdate(stopped, "r2"))
    }

    @Test
    fun `NF5 nie sledzacy i inny biezacy zwraca ten sam obiekt`() {
        val s = FollowState("r1", false)
        assertSame(s, followUpdate(s, "r2"))
    }

    @Test
    fun `NF5 nie sledzacy i brak biezacego zwraca ten sam obiekt`() {
        val s = FollowState("r1", false)
        assertSame(s, followUpdate(s, null))
    }

    @Test
    fun `NF6 sledzacy i ten sam biezacy zwraca ten sam obiekt`() {
        val s = FollowState("r1", true)
        assertSame(s, followUpdate(s, "r1"))
    }
}
