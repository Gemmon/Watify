package app.watify.data.social

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comments and their replies: C1 and C2. */
class DefaultCommentsRepositoryTest {
    private val server = CommentsServer()
    private val comments = DefaultCommentsRepository(server.network().api.comments)

    @After
    fun tearDown() = server.stop()

    private fun comment(id: String, body: String, parent: String? = null, edited: Boolean = false, replies: String? = null, removed: Boolean = false) =
        """{"author_display_name":"Ola","author_id":"${Fixtures.OWNER_ID}","body":"$body","created_at":"${Fixtures.AT}",""" +
            """"edited_at":${if (edited) "\"${Fixtures.AT}\"" else "null"},"id":"$id",""" +
            """"parent_id":${parent?.let { "\"$it\"" }},"removed":$removed,"track_id":"${Fixtures.TRACK_ID}"""" +
            (replies?.let { ""","replies":[$it]""" } ?: "") + "}"

    @Test
    fun `a page has first-level comments with their replies`() = net {
        val replies = comment(R1, "First", parent = Fixtures.COMMENT_ID) + "," + comment(R2, "Second", parent = Fixtures.COMMENT_ID)
        server.answer = {
            Fixtures.json(200, Fixtures.page(listOf(comment(Fixtures.COMMENT_ID, "Nice", edited = true, replies = replies)), "next"))
        }
        val page = (comments.list(Fixtures.TRACK_ID, limit = 7, cursor = "here") as ApiResult.Success).value
        val thread = page.items.single()
        assertEquals(Fixtures.COMMENT_ID, thread.id)
        assertEquals(Fixtures.TRACK_ID, thread.trackId)
        assertEquals(Fixtures.OWNER_ID, thread.authorId)
        assertEquals("Ola", thread.authorName)
        assertEquals("Nice", thread.content)
        assertEquals(Instant.parse(Fixtures.AT).toEpochMilli(), thread.createdAtMillis)
        assertTrue(thread.isEdited)
        assertNull(thread.parentId)
        assertEquals(listOf(R1, R2), thread.replies.map { it.id })
        assertEquals(listOf(Fixtures.COMMENT_ID, Fixtures.COMMENT_ID), thread.replies.map { it.parentId })
        assertTrue(thread.replies.all { it.replies.isEmpty() && !it.isEdited })
        assertEquals("next", page.next)

        val call = server.calls("GET", "/tracks/${Fixtures.TRACK_ID}/comments").single()
        assertEquals("7", call.url.queryParameter("limit"))
        assertEquals("here", call.url.queryParameter("cursor"))
    }

    @Test
    fun `a removed thread and a removed reply carry the flag`() = net {
        val reply = comment(R1, "Gone", parent = Fixtures.COMMENT_ID, removed = true) + "," + comment(R2, "Fine", parent = Fixtures.COMMENT_ID)
        server.answer = {
            Fixtures.json(200, Fixtures.page(listOf(comment(Fixtures.COMMENT_ID, "Gone", removed = true, replies = reply)), null))
        }
        val thread = (comments.list(Fixtures.TRACK_ID, limit = 7, cursor = null) as ApiResult.Success).value.items.single()
        assertTrue(thread.isRemoved)
        assertEquals(listOf(true, false), thread.replies.map { it.isRemoved })
    }

    @Test
    fun `a new comment has no parent`() = net {
        server.answer = { Fixtures.json(201, comment(Fixtures.COMMENT_ID, "Hello")) }
        val added = (comments.add(Fixtures.TRACK_ID, "Hello") as ApiResult.Success).value
        assertEquals("Hello", added.content)
        assertNull(added.parentId)
        val sent = server.calls("POST", "/tracks/${Fixtures.TRACK_ID}/comments").single().json()
        assertEquals("Hello", sent.str("body"))
        assertNull(sent.str("parent_id"))
    }

    @Test
    fun `a reply names its first-level comment`() = net {
        server.answer = { Fixtures.json(201, comment(R1, "Me too", parent = Fixtures.COMMENT_ID)) }
        val added = (comments.add(Fixtures.TRACK_ID, "Me too", Fixtures.COMMENT_ID) as ApiResult.Success).value
        assertEquals(Fixtures.COMMENT_ID, added.parentId)
        assertEquals(Fixtures.COMMENT_ID, server.seen.single().json().str("parent_id"))
    }

    @Test
    fun `a delete addresses the comment and returns its failure`() = net {
        server.answer = { Fixtures.empty(204) }
        assertEquals(ApiResult.Success(Unit), comments.delete(Fixtures.COMMENT_ID))
        server.answer = { Fixtures.empty(403) }
        assertEquals(ApiResult.Failure(ApiFailure.Http(403, null)), comments.delete(Fixtures.COMMENT_ID))
        assertEquals(2, server.calls("DELETE", "/comments/${Fixtures.COMMENT_ID}").size)
    }

    private companion object {
        const val R1 = "77777777-7777-4777-8777-777777777771"
        const val R2 = "77777777-7777-4777-8777-777777777772"
    }
}

/** Answers by path and remembers every request. */
private class CommentsServer : Dispatcher() {
    val seen = CopyOnWriteArrayList<RecordedRequest>()

    @Volatile
    var answer: (RecordedRequest) -> MockResponse = { Fixtures.empty(404) }
    val web = MockWebServer().also {
        it.dispatcher = this
        it.start()
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        seen += request
        return answer(request)
    }

    fun network(store: SessionStore = FakeSessionStore()) = Network(web.url("/").toString(), store)
    fun calls(method: String, path: String) = seen.filter { it.route == "$method $path" }
    fun stop() = web.close()
}

private val RecordedRequest.route: String get() = "$method ${url.encodedPath}"
private fun RecordedRequest.json(): JsonObject = Json.parseToJsonElement(body?.utf8().orEmpty()).jsonObject
private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

/** Real time, as the code under test may have timeouts of its own around real connections. */
private fun net(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }
