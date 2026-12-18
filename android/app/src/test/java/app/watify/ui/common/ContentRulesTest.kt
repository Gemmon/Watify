package app.watify.ui.common

import app.watify.ui.testing.testPlural
import app.watify.ui.testing.BOB
import app.watify.ui.testing.JAN
import app.watify.ui.testing.comment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentRulesTest {
    @Test
    fun `a playlist title has 1 to 100 characters without the space around it`() {
        assertEquals(FieldCheck.Ok("Mix"), checkPlaylistTitle("  Mix "))
        assertEquals(FieldCheck.Ok("x".repeat(100)), checkPlaylistTitle("x".repeat(100)))
        assertTrue(checkPlaylistTitle("x".repeat(101)) is FieldCheck.Invalid)
        assertTrue(checkPlaylistTitle("") is FieldCheck.Invalid)
        assertTrue(checkPlaylistTitle("   ") is FieldCheck.Invalid)
    }

    @Test
    fun `a comment has 1 to 2000 characters`() {
        assertEquals(FieldCheck.Ok("Nice"), checkComment(" Nice\n"))
        assertEquals(FieldCheck.Ok("x".repeat(2000)), checkComment("x".repeat(2000)))
        assertTrue(checkComment("x".repeat(2001)) is FieldCheck.Invalid)
        assertTrue(checkComment(" \n ") is FieldCheck.Invalid)
    }

    @Test
    fun `an empty search phrase means no phrase`() {
        assertEquals(FieldCheck.Ok<String?>(null), checkSearchQuery("  "))
        assertEquals(FieldCheck.Ok<String?>("house"), checkSearchQuery(" house "))
        assertTrue(checkSearchQuery("x".repeat(SEARCH_MAX_LENGTH + 1)) is FieldCheck.Invalid)
    }

    @Test
    fun `an emoji is one character`() {
        val note = String(Character.toChars(0x1F3B5))
        assertEquals(1, note.codePointLength())
        assertTrue(checkPlaylistTitle(note.repeat(100)) is FieldCheck.Ok)
    }

    @Test
    fun `only the author may edit a comment`() {
        val jans = comment("c1", authorId = JAN.id)
        assertTrue(canEditComment(JAN, jans))
        assertFalse(canEditComment(BOB, jans))
        assertFalse(canEditComment(null, jans))
        assertFalse(canEditComment(JAN, comment("c2", authorId = JAN.id, removed = true)))
    }

    @Test
    fun `the author and the owner of the track may delete a comment`() {
        val jans = comment("c1", authorId = JAN.id)
        assertTrue(canDeleteComment(JAN, jans, "u9"))
        assertTrue(canDeleteComment(BOB, jans, BOB.id))
        assertFalse(canDeleteComment(BOB, jans, "u9"))
        assertFalse(canDeleteComment(BOB, jans, null))
        assertFalse(canDeleteComment(null, jans, null))
    }

    @Test
    fun `counts use the singular only for one`() {
        assertEquals("1 track", testPlural("common_track_count", "one", 1))
        assertEquals("5 tracks", testPlural("common_track_count", "other", 5))
        assertEquals("0 tracks", testPlural("common_track_count", "other", 0))
    }

    @Test
    fun `a tempo shows a fraction only when it has one`() {
        assertEquals("128 BPM", formatBpm(128.0))
        assertEquals("92.5 BPM", formatBpm(92.5))
    }
}
