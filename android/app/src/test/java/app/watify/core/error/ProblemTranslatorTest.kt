package app.watify.core.error

import app.watify.R
import app.watify.ui.testing.testString
import app.watify.core.ApiFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages for failures: N1 to N4. */
class ProblemTranslatorTest {
    private val translator = ProblemTranslator { id, args -> testString(id, *args) }

    private fun say(status: Int, body: String?) = translator.translate(ApiFailure.Http(status, body))

    private fun body(status: Int, slug: String? = null, detail: String? = null, errors: String? = null) = listOfNotNull(
        slug?.let { "\"type\":\"https://watify.app/problems/$it\"" },
        "\"title\":\"Title\"",
        "\"status\":$status",
        detail?.let { "\"detail\":\"$it\"" },
        errors?.let { "\"errors\":$it" },
    ).joinToString(",", "{", "}")

    @Test
    fun `every type of the contract has its own message`() {
        val types = listOf(
            "email-not-verified", "account-banned", "invalid-token", "wrong-password", "password-required",
            "terms-not-accepted", "terms-outdated", "upload-banned", "upload-quota-exceeded", "upload-not-found",
            "upload-url-expired", "upload-too-large", "upload-not-audio", "illegal-transition", "stream-not-ready",
            "google-email-not-authoritative",
        )
        for (type in types) {
            val id = ProblemTranslator.BY_TYPE[type]
            assertNotNull(type, id)
            val message = testString(requireNotNull(id))
            assertEquals(type, message, say(403, body(403, type, detail = "Raw detail")))
        }
    }

    @Test
    fun `a Google email Google does not run says to use email and password (D-101)`() {
        val body = body(403, "google-email-not-authoritative", detail = "Raw detail")
        assertEquals(testString(R.string.errors_google_email_not_authoritative), say(403, body))
    }

    @Test
    fun `429 without a known type is too many attempts`() {
        assertEquals("Too many attempts. Wait a moment and try again.", say(429, body(429, detail = "Slow down")))
        assertEquals("Too many attempts. Wait a moment and try again.", say(429, body(429, "rate-limited", "Slow down")))
        assertEquals("Too many attempts. Wait a moment and try again.", say(429, null))
    }

    @Test
    fun `429 with a known type uses the message of the type`() {
        assertEquals(
            testString(ProblemTranslator.BY_TYPE.getValue("upload-quota-exceeded")),
            say(429, body(429, "upload-quota-exceeded", "Slow down")),
        )
    }

    @Test
    fun `422 joins the messages of its errors`() {
        val errors = """[{"loc":["body","title"],"msg":"Title is too long","type":"a"},{"loc":["body","tags"],"msg":"Too many tags","type":"b"}]"""
        val message = say(422, body(422, detail = "Invalid request", errors = errors))
        assertTrue(message, message.contains("Title is too long"))
        assertTrue(message, message.contains("Too many tags"))
        assertTrue(message, message.indexOf("Title is too long") < message.indexOf("Too many tags"))
    }

    @Test
    fun `422 without errors uses the detail`() {
        assertEquals("That word is not allowed", say(422, body(422, detail = "That word is not allowed")))
        assertEquals("That word is not allowed", say(422, body(422, detail = "That word is not allowed", errors = "null")))
        assertEquals("That word is not allowed", say(422, body(422, detail = "That word is not allowed", errors = "[]")))
    }

    @Test
    fun `another 4xx shows its detail`() {
        assertEquals("No such track", say(404, body(404, detail = "No such track")))
        assertEquals("The playlist is full", say(409, body(409, "playlist-full", "The playlist is full")))
    }

    @Test
    fun `a problem uses detail before the generic fallback`() {
        assertEquals("Service unavailable", say(500, body(500, detail = "Service unavailable")))
        assertEquals("Try again later", say(503, body(503, "unavailable", "Try again later")))
        assertEquals(GENERIC, say(502, null))
    }

    @Test
    fun `an unreadable body shows the general message`() {
        assertEquals(GENERIC, say(404, "<html>Not found</html>"))
        assertEquals(GENERIC, say(400, "{ broken"))
        assertEquals(GENERIC, translator.translate(ApiFailure.Unexpected("broken JSON")))
    }

    @Test
    fun `no network has its own message`() {
        assertEquals(
            "Could not reach Watify. Check your connection and try again.",
            translator.translate(ApiFailure.Network),
        )
    }

    @Test
    fun `strange JSON never throws and always gives some text`() {
        val bodies = listOf(
            "[]", "null", "5", "\"text\"", "{}", """{"type":5,"detail":{"a":1},"errors":{"b":2}}""",
            """{"detail":[{"loc":["query","limit"],"msg":"Too big","type":"x"}]}""", """{"errors":["a",null,{"msg":3}]}""",
        )
        for (body in bodies) for (status in listOf(400, 422, 429, 500)) {
            assertTrue("$status $body", say(status, body).isNotBlank())
        }
    }

    private companion object {
        const val GENERIC = "Something went wrong. Try again in a moment."
    }
}
