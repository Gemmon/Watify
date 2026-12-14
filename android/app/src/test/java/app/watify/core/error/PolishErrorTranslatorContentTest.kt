package app.watify.core.error

import app.watify.core.ApiFailure
import org.junit.Assert.assertEquals
import org.junit.Test

/** ER46–ER53 w docs/mobile-spec.md (tłumaczenia etapu 5). */
class PolishErrorTranslatorContentTest {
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
    fun `ER46 404 User not found`() {
        assertEquals("Nie ma takiego użytkownika.", t(404, detail("User not found")))
    }

    @Test
    fun `ER47 403 You can only edit your own recordings`() {
        assertEquals("Możesz edytować tylko własne nagrania.", t(403, detail("You can only edit your own recordings")))
    }

    @Test
    fun `ER48 403 You can only delete your own recordings`() {
        assertEquals("Możesz usuwać tylko własne nagrania.", t(403, detail("You can only delete your own recordings")))
    }

    @Test
    fun `ER49 q string_too_short min_length 2`() {
        assertEquals(
            "Fraza: musi mieć co najmniej 2 znaki",
            t422(item("""["query","q"]""", "string_too_short", """{"min_length":2}""")),
        )
    }

    @Test
    fun `ER50 q string_too_long max_length 100`() {
        assertEquals(
            "Fraza: może mieć najwyżej 100 znaków",
            t422(item("""["query","q"]""", "string_too_long", """{"max_length":100}""")),
        )
    }

    @Test
    fun `ER51 visibility literal_error`() {
        assertEquals(
            "Widoczność: nieprawidłowa wartość",
            t422(item("""["body","visibility"]""", "literal_error", """{"expected":"'public' or 'unlisted'"}""")),
        )
    }

    @Test
    fun `ER52 user_id uuid_parsing daje Nieprawidłowe dane`() {
        assertEquals("Nieprawidłowe dane.", t422(item("""["path","user_id"]""", "uuid_parsing")))
    }

    @Test
    fun `ER53 pusty tytuł w PATCH`() {
        assertEquals(
            "Tytuł: pole nie może być puste",
            t422(item("""["body","title"]""", "string_too_short", """{"min_length":1}""")),
        )
    }
}
