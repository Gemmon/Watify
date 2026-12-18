package app.watify.data.safety

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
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
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reports and blocking: C3 and C4. */
class DefaultSafetyRepositoryTest {
    private val server = SafetyServer()
    private val safety = DefaultSafetyRepository(server.network().api.moderation)

    @After
    fun tearDown() = server.stop()

    private fun report(code: Int) = Fixtures.json(
        code,
        """{"created_at":"${Fixtures.AT}","details":null,"id":"${Fixtures.COMMENT_ID}","reason":"spam","status":"open",""" +
            """"target_id":"${Fixtures.TRACK_ID}","target_type":"track"}""",
    )

    @Test
    fun `a report names its target, reason and details`() = net {
        server.answer = { report(201) }
        assertEquals(
            ApiResult.Success(Unit),
            safety.report(ReportTarget.Track, Fixtures.TRACK_ID, ReportReason.Copyright, "My song"),
        )
        val sent = server.calls("POST", "/reports").single().json()
        assertEquals("track", sent.str("target_type"))
        assertEquals(Fixtures.TRACK_ID, sent.str("target_id"))
        assertEquals("copyright", sent.str("reason"))
        assertEquals("My song", sent.str("details"))
    }

    @Test
    fun `every target and reason has its API name and details are optional`() = net {
        server.answer = { report(201) }
        for (target in ReportTarget.entries) safety.report(target, Fixtures.TRACK_ID, ReportReason.Spam, null)
        for (reason in ReportReason.entries) safety.report(ReportTarget.Track, Fixtures.TRACK_ID, reason, null)
        val sent = server.seen.map { it.json() }
        assertEquals(listOf("track", "comment", "user", "playlist"), sent.take(4).map { it.str("target_type") })
        assertEquals(listOf("abuse", "spam", "copyright", "other"), sent.drop(4).map { it.str("reason") })
        assertTrue(sent.all { it.str("details") == null })
    }

    @Test
    fun `copyright can be chosen only for tracks and playlists`() {
        for (target in ReportTarget.entries) {
            val expected = target == ReportTarget.Track || target == ReportTarget.Playlist
            assertEquals("$target", expected, ReportReason.Copyright in reasonsFor(target))
            assertTrue("$target", reasonsFor(target).containsAll(listOf(ReportReason.Abuse, ReportReason.Spam, ReportReason.Other)))
        }
    }

    @Test
    fun `a blocked user is in justBlocked until unblocked`() = net {
        server.answer = { Fixtures.empty(204) }
        assertEquals(emptySet<String>(), safety.justBlocked.value)
        assertEquals(ApiResult.Success(Unit), safety.block(Fixtures.USER_ID))
        assertEquals(ApiResult.Success(Unit), safety.block(Fixtures.OWNER_ID))
        assertEquals(setOf(Fixtures.USER_ID, Fixtures.OWNER_ID), safety.justBlocked.value)
        assertEquals(ApiResult.Success(Unit), safety.unblock(Fixtures.USER_ID))
        assertEquals(setOf(Fixtures.OWNER_ID), safety.justBlocked.value)
        assertEquals(
            listOf("PUT", "PUT", "DELETE"),
            server.seen.map { it.method },
        )
        assertEquals("/users/${Fixtures.USER_ID}/block", server.seen.last().url.encodedPath)
    }

    private fun myReport(id: String, type: String, state: String, outcome: String?, label: String?) =
        """{"id":"$id","outcome":${outcome?.let { "\"$it\"" }},"state":"$state","submitted_at":"${Fixtures.AT}",""" +
            """"target_label":${label?.let { "\"$it\"" }},"target_type":"$type"}"""

    @Test
    fun `my reports show the label, target, date and a coarse status`() = net {
        val ids = listOf(Fixtures.TRACK_ID, Fixtures.COMMENT_ID, Fixtures.USER_ID, Fixtures.OWNER_ID)
        val items = listOf(
            myReport(ids[0], "track", "open", null, "Night drive"),
            myReport(ids[1], "comment", "resolved", "action_taken", "Nice one"),
            myReport(ids[2], "user", "resolved", "no_action", "Jan"),
            myReport(ids[3], "playlist", "resolved", null, null),
        )
        server.answer = { Fixtures.json(200, """{"items":[${items.joinToString(",")}],"next_cursor":"c2"}""") }
        val page = (safety.myReports(cursor = "c1") as ApiResult.Success).value
        assertEquals("c2", page.next)
        assertEquals(listOf(ReportTarget.Track, ReportTarget.Comment, ReportTarget.User, ReportTarget.Playlist), page.items.map { it.target })
        assertEquals(
            listOf(ReportStatus.Open, ReportStatus.ActionTaken, ReportStatus.NoAction, ReportStatus.NoAction),
            page.items.map { it.status },
        )
        assertEquals(listOf("Night drive", "Nice one", "Jan", null), page.items.map { it.targetLabel })
        assertEquals(ids, page.items.map { it.id })
        assertEquals(java.time.Instant.parse(Fixtures.AT).toEpochMilli(), page.items.first().submittedAtMillis)
        val sent = server.calls("GET", "/me/reports").single()
        assertEquals("c1", sent.url.queryParameter("cursor"))
    }

    @Test
    fun `a failed list of my reports is a failure`() = net {
        server.answer = { Fixtures.empty(500) }
        assertTrue(safety.myReports() is ApiResult.Failure)
    }

    @Test
    fun `a failed block hides nothing`() = net {
        server.answer = { Fixtures.empty(404) }
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), safety.block(Fixtures.USER_ID))
        assertEquals(emptySet<String>(), safety.justBlocked.value)
    }
}

/** Answers by path and remembers every request. */
private class SafetyServer : Dispatcher() {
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
