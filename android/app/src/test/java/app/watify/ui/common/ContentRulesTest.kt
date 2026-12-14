package app.watify.ui.common

import app.watify.data.account.User
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import app.watify.data.social.Comment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** CR1–CR15 w docs/mobile-spec.md (`ContentRules.kt`). */
class ContentRulesTest {
    private val tooShort = SearchQueryCheck.Invalid("Wpisz co najmniej 2 znaki")
    private val tooLong = SearchQueryCheck.Invalid("Wpisz najwyżej 100 znaków")

    private val owner = User(id = "owner-1", email = "o@example.com", displayName = "Właściciel")
    private val other = User(id = "other-1", email = "x@example.com", displayName = "Inny")
    private val admin = User(id = "admin-1", email = "a@example.com", displayName = "Admin", isAdmin = true)
    private val adminOwner = User(id = "owner-1", email = "o@example.com", displayName = "Właściciel", isAdmin = true)

    private val recording = Recording(
        id = "rec-1", title = "Demo", authorName = "Właściciel", durationSeconds = 1.0, sizeBytes = 1,
        createdAtMillis = 0, ownerId = "owner-1",
    )

    private val comment = Comment(
        id = "c-1", recordingId = "rec-1", authorId = "owner-1", authorName = "Właściciel",
        content = "Hej", createdAtMillis = 0,
    )

    // --- checkSearchQuery ---

    @Test
    fun `CR1 pusta fraza lub same białe znaki daje Ok null`() {
        assertEquals(SearchQueryCheck.Ok(null), checkSearchQuery(""))
        assertEquals(SearchQueryCheck.Ok(null), checkSearchQuery("   "))
        assertEquals(SearchQueryCheck.Ok(null), checkSearchQuery("\t\n"))
    }

    @Test
    fun `CR2 fraza jest obcinana`() {
        assertEquals(SearchQueryCheck.Ok("jazz"), checkSearchQuery("  jazz "))
    }

    @Test
    fun `CR3 jeden znak jest za krótki, także po obcięciu`() {
        assertEquals(tooShort, checkSearchQuery("a"))
        assertEquals(tooShort, checkSearchQuery(" a "))
    }

    @Test
    fun `CR4 granice 2 i 100 znaków są dozwolone`() {
        assertEquals(SearchQueryCheck.Ok("ab"), checkSearchQuery("ab"))
        val hundred = "x".repeat(100)
        assertEquals(SearchQueryCheck.Ok(hundred), checkSearchQuery(hundred))
    }

    @Test
    fun `CR5 101 znaków jest za długie`() {
        assertEquals(tooLong, checkSearchQuery("x".repeat(101)))
    }

    @Test
    fun `CR6 długość liczona w punktach kodowych`() {
        assertEquals(2, "😀".length) // 2 jednostki UTF-16
        assertEquals(tooShort, checkSearchQuery("😀"))
        assertEquals(SearchQueryCheck.Ok("😀😀"), checkSearchQuery("😀😀"))
    }

    @Test
    fun `CR7 znaki specjalne bez zmian`() {
        assertEquals(SearchQueryCheck.Ok("50%"), checkSearchQuery("50%"))
        assertEquals(SearchQueryCheck.Ok("k_5"), checkSearchQuery("k_5"))
    }

    @Test
    fun `CR8 100 emoji to 200 jednostek UTF-16 i jest dozwolone`() {
        val emojis = "😀".repeat(100)
        assertEquals(200, emojis.length)
        assertEquals(SearchQueryCheck.Ok(emojis), checkSearchQuery(emojis))
    }

    // --- Uprawnienia ---

    @Test
    fun `CR10 canEditRecording tylko właściciel`() {
        assertTrue("właściciel", canEditRecording(owner, recording))
        assertFalse("inny", canEditRecording(other, recording))
        assertFalse("admin (nie właściciel)", canEditRecording(admin, recording))
        assertFalse("gość", canEditRecording(null, recording))
    }

    @Test
    fun `CR11 canDeleteRecording właściciel lub administrator`() {
        assertTrue("właściciel", canDeleteRecording(owner, recording))
        assertFalse("inny", canDeleteRecording(other, recording))
        assertTrue("admin", canDeleteRecording(admin, recording))
        assertTrue("admin-właściciel", canDeleteRecording(adminOwner, recording))
        assertFalse("gość", canDeleteRecording(null, recording))
    }

    @Test
    fun `CR12 canDeleteComment autor lub administrator`() {
        assertTrue("autor", canDeleteComment(owner, comment))
        assertFalse("inny", canDeleteComment(other, comment))
        assertTrue("admin", canDeleteComment(admin, comment))
        assertFalse("gość", canDeleteComment(null, comment))
    }

    // --- Widoczność i teksty ---

    @Test
    fun `CR13 opcje i etykiety widoczności`() {
        assertEquals(listOf(Visibility.Public, Visibility.Unlisted), VISIBILITY_OPTIONS)
        assertEquals("Publiczne", visibilityLabel(Visibility.Public))
        assertEquals("Niepubliczne (dostęp przez link)", visibilityLabel(Visibility.Unlisted))
    }

    @Test
    fun `CR14 komunikat po usunięciu nagrania`() {
        assertEquals("Usunięto nagranie „Demo”.", deletedRecordingMessage("Demo"))
    }

    @Test
    fun `CR15 odmiana liczby nagrań`() {
        assertEquals("0 nagrań", recordingsLabel(0))
        assertEquals("1 nagranie", recordingsLabel(1))
        assertEquals("3 nagrania", recordingsLabel(3))
        assertEquals("5 nagrań", recordingsLabel(5))
        assertEquals("12 nagrań", recordingsLabel(12))
        assertEquals("22 nagrania", recordingsLabel(22))
    }
}
