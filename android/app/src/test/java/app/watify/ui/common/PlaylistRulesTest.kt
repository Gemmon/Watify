package app.watify.ui.common

import app.watify.data.account.User
import app.watify.data.recordings.Visibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** CR20–CR32 w docs/mobile-spec.md (reguły playlist w `ContentRules.kt`). */
class PlaylistRulesTest {
    private val nameEmpty = FieldCheck.Invalid("Podaj nazwę playlisty")
    private val nameTooLong = FieldCheck.Invalid("Nazwa może mieć najwyżej 100 znaków")
    private val descriptionTooLong = FieldCheck.Invalid("Opis może mieć najwyżej 500 znaków")

    private val emoji = "😀" // 😀 — jeden punkt kodowy, dwie jednostki UTF-16

    private val owner = User(id = "u1", email = "jan@example.com", displayName = "Jan")
    private val other = User(id = "u2", email = "bob@example.com", displayName = "Bob")
    private val admin = User(id = "u9", email = "admin@example.com", displayName = "Admin", isAdmin = true)
    private val adminOwner = User(id = "u1", email = "jan@example.com", displayName = "Jan", isAdmin = true)

    // --- checkPlaylistName ---

    @Test
    fun `CR20 pusta nazwa lub same białe znaki daje Invalid`() {
        assertEquals(nameEmpty, checkPlaylistName(""))
        assertEquals(nameEmpty, checkPlaylistName("   "))
        assertEquals(nameEmpty, checkPlaylistName("\t\n"))
    }

    @Test
    fun `CR21 nazwa jest obcinana`() {
        assertEquals(FieldCheck.Ok("Bieganie"), checkPlaylistName("  Bieganie "))
    }

    @Test
    fun `CR22 granica 100 znaków`() {
        val hundred = "x".repeat(100)
        assertEquals(FieldCheck.Ok(hundred), checkPlaylistName(hundred))
        assertEquals(nameTooLong, checkPlaylistName("x".repeat(101)))
    }

    @Test
    fun `CR23 długość nazwy liczona w punktach kodowych`() {
        val hundred = emoji.repeat(100)
        assertEquals(200, hundred.length)
        assertEquals(FieldCheck.Ok(hundred), checkPlaylistName(hundred))
        assertEquals(nameTooLong, checkPlaylistName(emoji.repeat(101)))
    }

    // --- checkPlaylistDescription ---

    @Test
    fun `CR24 pusty opis lub same białe znaki daje Ok null`() {
        assertEquals(FieldCheck.Ok(null), checkPlaylistDescription(""))
        assertEquals(FieldCheck.Ok(null), checkPlaylistDescription("  \n "))
    }

    @Test
    fun `CR25 opis obcinany na brzegach, nowe wiersze w środku zostają`() {
        assertEquals(FieldCheck.Ok("opis\ndrugi wiersz"), checkPlaylistDescription(" opis\ndrugi wiersz "))
    }

    @Test
    fun `CR26 granica 500 znaków w punktach kodowych`() {
        val fiveHundred = "x".repeat(500)
        assertEquals(FieldCheck.Ok(fiveHundred), checkPlaylistDescription(fiveHundred))
        assertEquals(descriptionTooLong, checkPlaylistDescription("x".repeat(501)))
        val emojis = emoji.repeat(500)
        assertEquals(FieldCheck.Ok(emojis), checkPlaylistDescription(emojis))
    }

    // --- moveItem ---

    @Test
    fun `CR27 moveItem przenosi element na wskazaną pozycję`() {
        val input = mutableListOf("a", "b", "c")
        assertEquals(listOf("b", "c", "a"), moveItem(input, 0, 2))
        assertEquals(listOf("c", "a", "b"), moveItem(input, 2, 0))
        assertEquals(listOf("b", "a", "c"), moveItem(input, 0, 1))
        assertEquals(listOf("a", "b", "c"), moveItem(input, 1, 1))
        assertEquals("wejście niezmienione", listOf("a", "b", "c"), input)
    }

    @Test
    fun `CR28 moveItem poza zakresem zwraca niezmienioną kopię`() {
        val input = mutableListOf("a", "b")
        for ((from, to) in listOf(0 to 5, -1 to 0, 0 to -1)) {
            val result = moveItem(input, from, to)
            assertEquals("moveItem($from, $to)", listOf("a", "b"), result)
            assertNotSame("moveItem($from, $to) zwraca kopię", input, result)
        }
        assertEquals("wejście niezmienione", listOf("a", "b"), input)

        val empty = mutableListOf<String>()
        val result = moveItem(empty, 0, 0)
        assertEquals(emptyList<String>(), result)
        assertNotSame(empty, result)
        assertEquals(emptyList<String>(), empty)
    }

    @Test
    fun `CR28 moveItem w zakresie także zwraca nową instancję`() {
        // LUKA: CR28 wymaga kopii („nie ta sama instancja”) dla indeksów poza zakresem; czy dotyczy też
        // (1, 1) z CR27 — nie wiadomo. Przyjęto, że moveItem zawsze zwraca nową listę.
        val input = mutableListOf("a", "b", "c")
        val result = moveItem(input, 1, 1)
        assertNotSame(input, result)
        assertEquals(listOf("a", "b", "c"), input)
    }

    // --- playlistCountLabel ---

    @Test
    fun `CR29 playlistCountLabel odmienia liczbę nagrań`() {
        val expected = mapOf(
            0 to "0 nagrań", 1 to "1 nagranie", 2 to "2 nagrania", 4 to "4 nagrania",
            5 to "5 nagrań", 12 to "12 nagrań", 22 to "22 nagrania", 112 to "112 nagrań",
        )
        for ((count, label) in expected) assertEquals("count = $count", label, playlistCountLabel(count))
    }

    // --- uprawnienia ---

    @Test
    fun `CR30 canEditPlaylist tylko dla właściciela`() {
        assertTrue(canEditPlaylist(owner, "u1"))
        assertFalse(canEditPlaylist(other, "u1"))
        assertFalse(canEditPlaylist(admin, "u1"))
        assertFalse(canEditPlaylist(null, "u1"))
    }

    @Test
    fun `CR31 canDeletePlaylist dla właściciela i administratora`() {
        assertTrue(canDeletePlaylist(owner, "u1"))
        assertFalse(canDeletePlaylist(other, "u1"))
        assertTrue(canDeletePlaylist(admin, "u1"))
        assertTrue(canDeletePlaylist(adminOwner, "u1"))
        assertFalse(canDeletePlaylist(null, "u1"))
    }

    // --- etykiety ---

    @Test
    fun `CR32 etykiety widoczności i komunikat po usunięciu`() {
        assertEquals("Publiczna", playlistVisibilityLabel(Visibility.Public))
        assertEquals("Niepubliczna (dostęp przez link)", playlistVisibilityLabel(Visibility.Unlisted))
        assertEquals("Usunięto playlistę „Bieganie”.", deletedPlaylistMessage("Bieganie"))
    }
}
