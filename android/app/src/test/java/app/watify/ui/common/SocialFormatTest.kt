package app.watify.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

/** SF1–SF7 w docs/mobile-spec.md. */
class SocialFormatTest {

    @Test
    fun `SF1 formatRatingValue`() {
        assertEquals("3", formatRatingValue(3.0))
        assertEquals("3,5", formatRatingValue(3.5))
        assertEquals("0,5", formatRatingValue(0.5))
        assertEquals("5", formatRatingValue(5.0))
    }

    @Test
    fun `SF2 formatAverage jedno miejsce po przecinku polowki w gore`() {
        assertEquals("4,3", formatAverage(4.25))
        assertEquals("4,0", formatAverage(4.0))
        assertEquals("1,7", formatAverage(1.6666666666666667))
        assertEquals("4,4", formatAverage(4.35))
        assertEquals("4,0", formatAverage(4.04))
    }

    @Test
    fun `SF3 ratingsLabel odmiana`() {
        val cases = mapOf(
            0 to "0 ocen", 1 to "1 ocena", 2 to "2 oceny", 4 to "4 oceny", 5 to "5 ocen",
            12 to "12 ocen", 22 to "22 oceny", 25 to "25 ocen", 112 to "112 ocen",
        )
        for ((n, expected) in cases) assertEquals("n=$n", expected, ratingsLabel(n))
    }

    @Test
    fun `SF4 likesLabel odmiana`() {
        assertEquals("1 polubienie", likesLabel(1))
        assertEquals("3 polubienia", likesLabel(3))
        assertEquals("12 polubień", likesLabel(12))
        assertEquals("0 polubień", likesLabel(0))
    }

    @Test
    fun `SF5 commentsLabel odmiana`() {
        assertEquals("1 komentarz", commentsLabel(1))
        assertEquals("3 komentarze", commentsLabel(3))
        assertEquals("5 komentarzy", commentsLabel(5))
        assertEquals("24 komentarze", commentsLabel(24))
    }

    @Test
    fun `SF6 starsText`() {
        assertEquals("3,5 z 5 gwiazdek", starsText(3.5))
        assertEquals("5 z 5 gwiazdek", starsText(5.0))
    }

    @Test
    fun `SF7 RATING_VALUES od 0,5 do 5 co 0,5`() {
        assertEquals(listOf(0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 4.5, 5.0), RATING_VALUES)
    }
}
