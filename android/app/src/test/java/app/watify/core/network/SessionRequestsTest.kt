package app.watify.core.network

import app.watify.BuildConfig
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.session.SessionStore
import app.watify.core.session.StoredSession
import app.watify.core.session.Tokens
import app.watify.core.session.User
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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

/** Headers and the repeat after a 401: S1 (with its `X-Client-Version`), S3 to S8 (and the storage client of P1). */
class SessionRequestsTest {
    private val server = SessionServer()
    private val store = FakeSessionStore(StoredSession(Tokens("old", "r-old"), USER))
    private val network = server.network(store)

    @After
    fun tearDown() = server.stop()

    @Test
    fun `a signed-in request carries the client header and the access token`() = net {
        server.answer = { Fixtures.json(200, Fixtures.page(emptyList())) }
        apiCall { network.api.browse.listTracks() }
        val request = server.seen.single()
        assertEquals("android", request.headers["X-Client"])
        assertEquals("Bearer old", request.headers["Authorization"])
    }

    @Test
    fun `a guest request carries the client header and no token`() = net {
        server.answer = { Fixtures.json(200, Fixtures.page(emptyList())) }
        apiCall { server.network().api.browse.listTracks() }
        val request = server.seen.single()
        assertEquals("android", request.headers["X-Client"])
        assertNull(request.headers["Authorization"])
    }

    @Test
    fun `every request carries the version code of the app next to the client header`() = net {
        server.answer = { Fixtures.json(200, Fixtures.page(emptyList())) }
        val versioned = Network(server.web.url("/").toString(), store, clientVersion = 10203)
        apiCall { versioned.api.browse.listTracks() }
        apiCall { Network(server.web.url("/").toString(), FakeSessionStore(), clientVersion = 7).api.browse.listTracks() }
        val (signedIn, guest) = server.seen
        assertEquals("10203", signedIn.headers["X-Client-Version"])
        assertEquals("android", signedIn.headers["X-Client"])
        assertEquals("7", guest.headers["X-Client-Version"])
    }

    @Test
    fun `an auth request carries the version code and never the token even with a session`() = net {
        server.answer = { Fixtures.json(200, TERMS) }
        apiCall { network.api.auth.currentTerms() }
        val request = server.seen.single()
        assertEquals("android", request.headers["X-Client"])
        assertTrue(request.headers["X-Client-Version"]!!.toInt() >= 0)
        assertNull(request.headers["Authorization"])
    }

    @Test
    fun `the refresh sends the refresh token in the body without an authorization header`() = net {
        server.answer = ::refreshable
        apiCall { network.api.browse.listTracks() }
        val refresh = server.calls("POST", "/auth/refresh").single()
        assertEquals("r-old", refresh.json().str("refresh_token"))
        assertEquals("android", refresh.headers["X-Client"])
        assertEquals(BuildConfig.VERSION_CODE.toString(), refresh.headers["X-Client-Version"])
        assertNull(refresh.headers["Authorization"])
    }

    @Test
    fun `a 401 for a guest starts no refresh`() = net {
        server.answer = { Fixtures.empty(401) }
        val result = apiCall { server.network().api.users.getMe() }
        assertEquals(ApiResult.Failure(ApiFailure.Http(401, null)), result)
        assertEquals(listOf("GET /me"), server.seen.map { it.route })
    }

    @Test
    fun `the new pair is stored before the request is repeated`() = net {
        val storedAtRepeat = CopyOnWriteArrayList<Tokens?>()
        server.answer = { request ->
            if (request.headers["Authorization"] == "Bearer new") storedAtRepeat += store.persisted?.tokens
            refreshable(request)
        }
        apiCall { network.api.browse.listTracks() }
        assertEquals(listOf<Tokens?>(Tokens("new", "r-new")), storedAtRepeat.toList())
        assertEquals(USER, store.persisted?.user)
    }

    @Test
    fun `a late 401 of a replaced token is repeated with the current one without another refresh`() = net {
        val lateArrived = CountDownLatch(1)
        val letLateGo = CountDownLatch(1)
        server.answer = { request ->
            if (request.url.encodedPath == "/genres" && request.headers["Authorization"] == "Bearer old") {
                lateArrived.countDown()
                letLateGo.await(10, TimeUnit.SECONDS)
            }
            refreshable(request)
        }
        val late = async(Dispatchers.IO) { apiCall { network.api.browse.listGenres() } }
        withContext(Dispatchers.IO) { lateArrived.await(10, TimeUnit.SECONDS) }
        assertTrue(apiCall { network.api.browse.listTracks() } is ApiResult.Success)
        letLateGo.countDown()

        val result = late.await()
        assertTrue("$result", result is ApiResult.Success)
        assertEquals(1, server.calls("POST", "/auth/refresh").size)
        assertEquals("Bearer new", server.calls("GET", "/genres").last().headers["Authorization"])
    }

    @Test
    fun `a repeated request that answers 401 again is not repeated a second time`() = net {
        server.answer = { request ->
            if (request.url.encodedPath == "/auth/refresh") Fixtures.json(200, Fixtures.tokens("new", "r-new"))
            else Fixtures.empty(401)
        }
        val result = apiCall { network.api.browse.listTracks() }
        assertEquals(ApiResult.Failure(ApiFailure.Http(401, null)), result)
        assertEquals(2, server.calls("GET", "/tracks").size)
        assertEquals(1, server.calls("POST", "/auth/refresh").size)
        assertEquals(Tokens("new", "r-new"), store.persisted?.tokens)
    }

    /** 401 for everything but the new token. */
    private fun refreshable(request: RecordedRequest): MockResponse = when {
        request.url.encodedPath == "/auth/refresh" -> Fixtures.json(200, Fixtures.tokens("new", "r-new"))
        request.headers["Authorization"] != "Bearer new" -> Fixtures.empty(401)
        request.url.encodedPath == "/genres" -> Fixtures.json(200, """{"genres":[]}""")
        else -> Fixtures.json(200, Fixtures.page(emptyList()))
    }

    private companion object {
        val USER = User(Fixtures.USER_ID, "jan@example.com", "Jan")
        const val TERMS = """{"published_at":"2026-11-20T10:15:30Z","version":"2026-01"}"""
    }
}

/** Answers by path and remembers every request. */
private class SessionServer : Dispatcher() {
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
