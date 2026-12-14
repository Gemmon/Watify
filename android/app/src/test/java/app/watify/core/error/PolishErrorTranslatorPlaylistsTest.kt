package app.watify.core.error

import app.watify.core.ApiFailure
import org.junit.Assert.assertEquals
import org.junit.Test

/** ER54–ER65 w docs/mobile-spec.md (tłumaczenia playlist). */
class PolishErrorTranslatorPlaylistsTest {
    private val translator = PolishErrorTranslator()

    private fun t(status: Int, body: String?): String = translator.translate(ApiFailure.Http(status, body))

    private fun detail(text: String) = """{"detail":"$text"}"""

    /** Jeden element listy 422. [ctx] — surowy obiekt JSON albo null (brak `ctx`). */
    private fun item(loc: String, type: String, ctx: String? = null, msg: String = "some message"): String {
        val ctxPart = if (ctx != null) ""","ctx":$ctx""" else ""
        return """{"type":"$type","loc":$loc,"msg":"$msg","input":null$ctxPart}"""
    }

    private fun t422(vararg items: String): String = t(422, """{"detail":[${items.joinToString(",")}]}""")

    @Test
    fun `ER54 404 Playlist not found`() {
        assertEquals("Nie znaleziono playlisty.", t(404, detail("Playlist not found")))
    }

    @Test
    fun `ER55 403 You can only edit your own playlists`() {
        assertEquals("Możesz zmieniać tylko własne playlisty.", t(403, detail("You can only edit your own playlists")))
    }

    @Test
    fun `ER56 403 You can only delete your own playlists`() {
        assertEquals("Możesz usuwać tylko własne playlisty.", t(403, detail("You can only delete your own playlists")))
    }

    @Test
    fun `ER57 404 Playlist item not found`() {
        assertEquals("Tego nagrania nie ma już w playliście.", t(404, detail("Playlist item not found")))
    }

    @Test
    fun `ER58 409 Recording already in playlist`() {
        assertEquals("To nagranie jest już w playliście.", t(409, detail("Recording already in playlist")))
    }

    @Test
    fun `ER59 409 Playlist is full`() {
        assertEquals("Playlista jest pełna — limit to 200 nagrań.", t(409, detail("Playlist is full")))
    }

    @Test
    fun `ER60 409 Order must list every playlist item exactly once`() {
        assertEquals(
            "Playlista zmieniła się w międzyczasie — spróbuj ponownie.",
            t(409, detail("Order must list every playlist item exactly once")),
        )
    }

    @Test
    fun `ER61 name string_too_short min_length 1`() {
        assertEquals(
            "Nazwa playlisty: pole nie może być puste",
            t422(item("""["body","name"]""", "string_too_short", """{"min_length":1}""")),
        )
    }

    @Test
    fun `ER61 name missing`() {
        assertEquals("Nazwa playlisty: pole jest wymagane", t422(item("""["body","name"]""", "missing")))
    }

    @Test
    fun `ER62 name string_too_long max_length 100`() {
        assertEquals(
            "Nazwa playlisty: może mieć najwyżej 100 znaków",
            t422(item("""["body","name"]""", "string_too_long", """{"max_length":100}""")),
        )
    }

    @Test
    fun `ER63 description string_too_long max_length 500`() {
        assertEquals(
            "Opis: może mieć najwyżej 500 znaków",
            t422(item("""["body","description"]""", "string_too_long", """{"max_length":500}""")),
        )
    }

    @Test
    fun `ER64 item_ids too_long bez etykiety`() {
        assertEquals(
            "Nieprawidłowe dane.",
            t422(item("""["body","item_ids"]""", "too_long", """{"field_type":"List","max_length":200,"actual_length":201}""")),
        )
    }

    @Test
    fun `ER64 element item_ids uuid_parsing bez etykiety`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["body","item_ids",2]""", "uuid_parsing")))
    }

    @Test
    fun `ER64 recording_id uuid_parsing bez etykiety`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["body","recording_id"]""", "uuid_parsing")))
    }

    @Test
    fun `ER64 contains uuid_parsing bez etykiety`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["query","contains"]""", "uuid_parsing")))
    }

    @Test
    fun `ER64 item_id w ścieżce uuid_parsing bez etykiety`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["path","item_id"]""", "uuid_parsing")))
    }

    @Test
    fun `ER64 playlist_id w ścieżce uuid_parsing bez etykiety`() {
        // Wiersz tabeli ER64 nie wymienia playlist_id, ale akapit nad tabelą tak („bez etykiety”).
        assertEquals("Nieprawidłowe dane.", t422(item("""["path","playlist_id"]""", "uuid_parsing")))
    }

    @Test
    fun `ER65 etykiety dotychczasowych pól bez zmian`() {
        assertEquals(
            "Nazwa wyświetlana: musi mieć co najmniej 3 znaki",
            t422(item("""["body","display_name"]""", "string_too_short", """{"min_length":3}""")),
        )
    }
}
