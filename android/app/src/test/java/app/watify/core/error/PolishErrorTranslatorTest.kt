package app.watify.core.error

import app.watify.core.ApiFailure
import org.junit.Assert.assertEquals
import org.junit.Test

/** ER1–ER45 w docs/mobile-spec.md. */
class PolishErrorTranslatorTest {
    private val translator = PolishErrorTranslator()

    private fun t(status: Int, body: String?): String = translator.translate(ApiFailure.Http(status, body))

    private fun detail(text: String) = """{"detail":"$text"}"""

    /** Jeden element listy 422. [ctx] — surowy obiekt JSON albo null (brak `ctx`). */
    private fun item(loc: String, type: String, ctx: String? = null, msg: String = "some message"): String {
        val ctxPart = if (ctx != null) ""","ctx":$ctx""" else ""
        return """{"type":"$type","loc":$loc,"msg":"$msg","input":null$ctxPart}"""
    }

    private fun body(loc: String) = """["body","$loc"]"""

    private fun t422(vararg items: String): String = t(422, """{"detail":[${items.joinToString(",")}]}""")

    // --- Stałe i wzorce `detail` ---

    @Test
    fun `ER1 401 Not authenticated`() {
        assertEquals("Zaloguj się, aby kontynuować.", t(401, detail("Not authenticated")))
    }

    @Test
    fun `ER2 401 Session expired or invalid`() {
        assertEquals("Sesja wygasła. Zaloguj się ponownie.", t(401, detail("Session expired or invalid")))
    }

    @Test
    fun `ER3 401 Invalid email or password`() {
        assertEquals("Nieprawidłowy e-mail lub hasło.", t(401, detail("Invalid email or password")))
    }

    @Test
    fun `ER4 409 Email already taken`() {
        assertEquals("Konto z tym adresem e-mail już istnieje.", t(409, detail("Email already taken")))
    }

    @Test
    fun `ER5 409 Display name already taken`() {
        assertEquals("Ta nazwa wyświetlana jest już zajęta.", t(409, detail("Display name already taken")))
    }

    @Test
    fun `ER6 404 Recording not found`() {
        assertEquals("Nie ma takiego nagrania.", t(404, detail("Recording not found")))
    }

    @Test
    fun `ER6 dopasowanie detail niezależne od statusu`() {
        // Algorytm (1): dopasowanie tekstowego `detail` niezależnie od statusu.
        assertEquals("Nie ma takiego nagrania.", t(400, detail("Recording not found")))
    }

    @Test
    fun `ER7 415 File is not a valid audio recording`() {
        assertEquals(
            "Plik nie jest prawidłowym nagraniem audio.",
            t(415, detail("File is not a valid audio recording")),
        )
    }

    @Test
    fun `ER8 413 z limitem w MB`() {
        assertEquals("Plik jest za duży. Limit to 100 MB.", t(413, detail("Maximum file size is 100 MB")))
        assertEquals("Plik jest za duży. Limit to 25 MB.", t(413, detail("Maximum file size is 25 MB")))
    }

    @Test
    fun `ER9 415 lista formatów przepisana bez zmian`() {
        assertEquals(
            "Nieobsługiwany format pliku. Dozwolone: .aac, .flac, .m4a, .mp3, .ogg, .wav.",
            t(415, detail("Supported formats: .aac, .flac, .m4a, .mp3, .ogg, .wav")),
        )
    }

    @Test
    fun `ER10 415 krótsza lista formatów`() {
        assertEquals(
            "Nieobsługiwany format pliku. Dozwolone: .mp3, .wav.",
            t(415, detail("Supported formats: .mp3, .wav")),
        )
    }

    @Test
    fun `ER11 429 Too many login attempts`() {
        assertEquals(
            "Zbyt wiele prób logowania. Spróbuj ponownie za kilka minut.",
            t(429, detail("Too many login attempts")),
        )
    }

    @Test
    fun `ER11 429 Too many login attempts z dopiskiem`() {
        assertEquals(
            "Zbyt wiele prób logowania. Spróbuj ponownie za kilka minut.",
            t(429, detail("Too many login attempts. Try again in 60 seconds.")),
        )
    }

    // --- Reguły 422 ---

    @Test
    fun `ER12 hasło za krótkie min_length 8`() {
        assertEquals(
            "Hasło: musi mieć co najmniej 8 znaków",
            t422(item(body("password"), "string_too_short", """{"min_length":8}""")),
        )
    }

    @Test
    fun `ER13 hasło za długie max_length 128`() {
        assertEquals(
            "Hasło: może mieć najwyżej 128 znaków",
            t422(item(body("password"), "string_too_long", """{"max_length":128}""")),
        )
    }

    @Test
    fun `ER14 nazwa wyświetlana za krótka i za długa`() {
        assertEquals(
            "Nazwa wyświetlana: musi mieć co najmniej 3 znaki",
            t422(item(body("display_name"), "string_too_short", """{"min_length":3}""")),
        )
        assertEquals(
            "Nazwa wyświetlana: może mieć najwyżej 30 znaków",
            t422(item(body("display_name"), "string_too_long", """{"max_length":30}""")),
        )
    }

    @Test
    fun `ER15 pusty tytuł min_length 1`() {
        assertEquals(
            "Tytuł: pole nie może być puste",
            t422(item(body("title"), "string_too_short", """{"min_length":1}""")),
        )
    }

    @Test
    fun `ER16 tytuł za długi max_length 200`() {
        assertEquals(
            "Tytuł: może mieć najwyżej 200 znaków",
            t422(item(body("title"), "string_too_long", """{"max_length":200}""")),
        )
    }

    @Test
    fun `ER17 email value_error bez ctx`() {
        assertEquals(
            "E-mail: nieprawidłowy adres e-mail",
            t422(item(body("email"), "value_error")),
        )
    }

    @Test
    fun `ER18 brak pliku missing`() {
        assertEquals("Plik: pole jest wymagane", t422(item(body("file"), "missing")))
    }

    @Test
    fun `ER19 puste hasło min_length 1`() {
        assertEquals(
            "Hasło: pole nie może być puste",
            t422(item(body("password"), "string_too_short", """{"min_length":1}""")),
        )
    }

    @Test
    fun `ER20 odmiana min_length 1 dla display_name daje regułę pusty`() {
        assertEquals(
            "Nazwa wyświetlana: pole nie może być puste",
            t422(item(body("display_name"), "string_too_short", """{"min_length":1}""")),
        )
    }

    @Test
    fun `ER20 odmiana min_length 2 5 12 22`() {
        fun min(n: Int) = t422(item(body("display_name"), "string_too_short", """{"min_length":$n}"""))
        assertEquals("Nazwa wyświetlana: musi mieć co najmniej 2 znaki", min(2))
        assertEquals("Nazwa wyświetlana: musi mieć co najmniej 5 znaków", min(5))
        assertEquals("Nazwa wyświetlana: musi mieć co najmniej 12 znaków", min(12))
        assertEquals("Nazwa wyświetlana: musi mieć co najmniej 22 znaki", min(22))
    }

    @Test
    fun `ER20 odmiana pozostałe przypadki reguły 1 2-4 poza 12-14`() {
        fun max(n: Int) = t422(item(body("title"), "string_too_long", """{"max_length":$n}"""))
        assertEquals("Tytuł: może mieć najwyżej 1 znak", max(1))
        assertEquals("Tytuł: może mieć najwyżej 4 znaki", max(4))
        assertEquals("Tytuł: może mieć najwyżej 13 znaków", max(13))
        assertEquals("Tytuł: może mieć najwyżej 14 znaków", max(14))
        assertEquals("Tytuł: może mieć najwyżej 21 znaków", max(21))
        assertEquals("Tytuł: może mieć najwyżej 23 znaki", max(23))
        assertEquals("Tytuł: może mieć najwyżej 112 znaków", max(112))
    }

    @Test
    fun `ER21 dwa błędy w kolejności łączone znakiem nowej linii`() {
        assertEquals(
            "E-mail: pole jest wymagane\nHasło: musi mieć co najmniej 8 znaków",
            t422(
                item(body("email"), "missing"),
                item(body("password"), "string_too_short", """{"min_length":8}"""),
            ),
        )
    }

    @Test
    fun `ER22 dwa identyczne błędy dają jedną linię`() {
        val e = item(body("email"), "missing")
        assertEquals("E-mail: pole jest wymagane", t422(e, e))
    }

    @Test
    fun `ER23 nieznany typ błędu`() {
        assertEquals("E-mail: nieprawidłowa wartość", t422(item(body("email"), "unknown_type")))
    }

    @Test
    fun `ER24 loc body json_invalid`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["body"]""", "json_invalid")))
    }

    @Test
    fun `ER24 loc path recording_id uuid_parsing`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["path","recording_id"]""", "uuid_parsing")))
    }

    @Test
    fun `ER25 422 z pustą listą detail`() {
        assertEquals("Nieprawidłowe dane.", t(422, """{"detail":[]}"""))
    }

    @Test
    fun `ER25 422 bez detail`() {
        assertEquals("Nieprawidłowe dane.", t(422, """{"error":"x"}"""))
    }

    @Test
    fun `ER25 422 z treścią nie-JSON`() {
        assertEquals("Nieprawidłowe dane.", t(422, "Unprocessable Entity"))
    }

    // --- Teksty zależne od statusu ---

    @Test
    fun `ER26 401 z nieznanym detail lub pustą treścią`() {
        assertEquals("Zaloguj się, aby kontynuować.", t(401, detail("Something new")))
        assertEquals("Zaloguj się, aby kontynuować.", t(401, null))
    }

    @Test
    fun `ER27 404 nieznany`() {
        assertEquals("Nie znaleziono.", t(404, detail("Not Found")))
        assertEquals("Nie znaleziono.", t(404, null))
    }

    @Test
    fun `ER28 413 nieznany`() {
        assertEquals("Plik jest za duży.", t(413, detail("File exceeds the size limit")))
        assertEquals(
            "Plik jest za duży.",
            t(
                413,
                "<html><head><title>413 Request Entity Too Large</title></head><body>" +
                    "<center><h1>413 Request Entity Too Large</h1></center><hr><center>nginx</center>" +
                    "</body></html>",
            ),
        )
    }

    @Test
    fun `ER29 415 nieznany`() {
        assertEquals("Nieobsługiwany format pliku.", t(415, detail("Unsupported Media Type")))
        assertEquals("Nieobsługiwany format pliku.", t(415, null))
    }

    @Test
    fun `ER30 429 bez dopasowania do ER11`() {
        assertEquals("Zbyt wiele żądań. Spróbuj ponownie za chwilę.", t(429, detail("Rate limit exceeded")))
        assertEquals("Zbyt wiele żądań. Spróbuj ponownie za chwilę.", t(429, null))
    }

    @Test
    fun `ER31 500 502 503 dowolna treść`() {
        val expected = "Serwer jest chwilowo niedostępny. Spróbuj ponownie później."
        assertEquals(expected, t(500, "Internal Server Error"))
        assertEquals(expected, t(500, detail("boom")))
        assertEquals(expected, t(502, "<html><body><h1>502 Bad Gateway</h1></body></html>"))
        assertEquals(expected, t(503, null))
    }

    @Test
    fun `ER32 409 400 418 z nieznanym detail`() {
        val expected = "Coś poszło nie tak. Spróbuj ponownie."
        assertEquals(expected, t(409, detail("Something new")))
        assertEquals(expected, t(400, detail("Something new")))
        assertEquals(expected, t(418, detail("Something new")))
    }

    @Test
    fun `ER33 brak sieci`() {
        assertEquals(
            "Brak połączenia z serwerem. Sprawdź połączenie z internetem.",
            translator.translate(ApiFailure.Network),
        )
    }

    @Test
    fun `ER34 nieoczekiwany błąd`() {
        assertEquals("Coś poszło nie tak. Spróbuj ponownie.", translator.translate(ApiFailure.Unexpected("boom")))
        assertEquals("Coś poszło nie tak. Spróbuj ponownie.", translator.translate(ApiFailure.Unexpected()))
    }

    // --- Społeczność (etap 4): ER35–ER45 ---

    @Test
    fun `ER35 404 Comment not found`() {
        assertEquals("Nie ma takiego komentarza.", t(404, detail("Comment not found")))
    }

    @Test
    fun `ER36 403 You can only delete your own comments`() {
        assertEquals(
            "Możesz usuwać tylko własne komentarze.",
            t(403, detail("You can only delete your own comments")),
        )
    }

    @Test
    fun `ER37 403 z nieznanym detail lub pusta trescia`() {
        val expected = "Nie masz uprawnień do tej operacji."
        assertEquals(expected, t(403, detail("Something new")))
        assertEquals(expected, t(403, null))
        assertEquals(expected, t(403, ""))
    }

    @Test
    fun `ER38 value multiple_of`() {
        assertEquals(
            "Ocena: musi być wielokrotnością 0,5",
            t422(item(body("value"), "multiple_of", """{"multiple_of":0.5}""")),
        )
    }

    @Test
    fun `ER39 value greater_than_equal`() {
        assertEquals(
            "Ocena: musi wynosić co najmniej 0,5",
            t422(item(body("value"), "greater_than_equal", """{"ge":0.5}""")),
        )
    }

    @Test
    fun `ER40 value less_than_equal bez zbednego przecinka`() {
        assertEquals(
            "Ocena: może wynosić najwyżej 5",
            t422(item(body("value"), "less_than_equal", """{"le":5.0}""")),
        )
    }

    @Test
    fun `ER41 value float_type i missing`() {
        assertEquals("Ocena: musi być liczbą", t422(item(body("value"), "float_type")))
        assertEquals("Ocena: pole jest wymagane", t422(item(body("value"), "missing")))
    }

    @Test
    fun `ER42 content string_too_short`() {
        assertEquals(
            "Komentarz: pole nie może być puste",
            t422(item(body("content"), "string_too_short", """{"min_length":1}""")),
        )
    }

    @Test
    fun `ER43 content string_too_long`() {
        assertEquals(
            "Komentarz: może mieć najwyżej 1000 znaków",
            t422(item(body("content"), "string_too_long", """{"max_length":1000}""")),
        )
    }

    @Test
    fun `ER44 value multiple_of bez ctx`() {
        assertEquals("Ocena: nieprawidłowa wartość", t422(item(body("value"), "multiple_of")))
    }

    @Test
    fun `ER44 brak liczby w ctx lub ctx nieliczbowe`() {
        assertEquals(
            "Ocena: nieprawidłowa wartość",
            t422(item(body("value"), "greater_than_equal", """{"ge":"pół"}""")),
        )
        assertEquals(
            "Ocena: nieprawidłowa wartość",
            t422(item(body("value"), "less_than_equal", """{}""")),
        )
    }

    @Test
    fun `ER45 niepoprawny comment_id w sciezce`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["path","comment_id"]""", "uuid_parsing")))
    }
}
