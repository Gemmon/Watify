package app.watify.core.network

import app.watify.core.ApiResult
import app.watify.core.session.StoredSession
import app.watify.core.session.Tokens
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A refresh token works once: using it again ends every session of the user (S3 to S6). */
class SessionRefreshTest {
    private val server = MockWebServer()
    private val refreshes = AtomicInteger()
    private val store = FakeSessionStore(StoredSession(Tokens("old", "r1")))

    /** The answer to a refresh; the API behaves as the real one for everything else. */
    private var onRefresh: () -> MockResponse = { Fixtures.json(200, Fixtures.tokens("new", "r2")) }

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/auth/refresh" -> {
                    refreshes.incrementAndGet()
                    Thread.sleep(100)
                    onRefresh()
                }
                request.headers["Authorization"] == "Bearer old" -> Fixtures.problem(401, "invalid-token")
                else -> Fixtures.json(200, Fixtures.page(listOf(Fixtures.track())))
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.close()

    private fun callTenTimes() = runBlocking {
        val api = Network(server.url("/").toString(), store).api
        List(10) { async(Dispatchers.IO) { apiCall { api.browse.listTracks() } } }.awaitAll()
    }

    @Test
    fun `ten calls with an expired token refresh once and all succeed`() {
        val results = callTenTimes()
        assertTrue("$results", results.all { it is ApiResult.Success })
        assertEquals(1, refreshes.get())
        assertEquals(Tokens("new", "r2"), store.persisted?.tokens)
    }

    @Test
    fun `a refused refresh ends the session after one attempt`() {
        onRefresh = { Fixtures.problem(401, "invalid-refresh-token") }
        callTenTimes()
        assertEquals(1, refreshes.get())
        assertEquals(null, store.persisted)
    }

    @Test
    fun `a server error during the refresh keeps the session`() {
        onRefresh = { Fixtures.empty(503) }
        val results = callTenTimes()
        assertTrue("$results", results.all { it is ApiResult.Failure })
        assertEquals(Tokens("old", "r1"), store.persisted?.tokens)
    }
}
