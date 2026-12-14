package app.watify.data.users

import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Names of creators: T1. */
class CachedUserNamesTest {
    private val server = NamesServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val names = CachedUserNames(server.network().api.follows, scope)

    @After
    fun tearDown() {
        scope.cancel()
        server.stop()
    }

    private fun profile(request: RecordedRequest): MockResponse {
        val id = request.url.pathSegments.last()
        return Fixtures.json(
            200,
            """{"display_name":"Name ${id.first()}","followed_by_me":false,"followers":1,"following":2,"id":"$id"}""",
        )
    }

    @Test
    fun `each user is asked for once however often the id is given`() = net {
        server.answer = ::profile
        assertEquals(mapOf(A to "Name a", B to "Name b"), names.resolve(listOf(A, B, A, A)))
        assertEquals(mapOf(A to "Name a"), names.resolve(listOf(A)))
        assertEquals(setOf("GET /users/$A", "GET /users/$B"), server.seen.map { it.route }.toSet())
        assertEquals(2, server.seen.size)
    }

    @Test
    fun `rows that need the same name at the same time share one request`() = net {
        val letGo = CountDownLatch(1)
        server.answer = { letGo.await(10, TimeUnit.SECONDS); profile(it) }
        val rows = List(8) { async { names.resolve(listOf(A)) } }
        eventually { server.seen.isNotEmpty() }
        delay(50)
        letGo.countDown()
        for (row in rows) assertEquals(mapOf(A to "Name a"), row.await())
        assertEquals(1, server.seen.size)
    }

    @Test
    fun `the others still get the name when the first one to ask goes away`() = net {
        val letGo = CountDownLatch(1)
        server.answer = { letGo.await(10, TimeUnit.SECONDS); profile(it) }
        val first = launch { names.resolve(listOf(A)) }
        eventually { server.seen.isNotEmpty() }
        val second = async { names.resolve(listOf(A)) }
        delay(50)
        first.cancel()
        letGo.countDown()
        assertEquals(mapOf(A to "Name a"), second.await())
        assertEquals(1, server.seen.size)
    }

    @Test
    fun `a name that cannot be read is missing and is asked for again next time`() = net {
        server.answer = { if (it.url.pathSegments.last() == B) Fixtures.empty(503) else profile(it) }
        assertEquals(mapOf(A to "Name a"), names.resolve(listOf(A, B)))
        server.answer = ::profile
        assertEquals(mapOf(A to "Name a", B to "Name b"), names.resolve(listOf(A, B)))
        assertEquals(1, server.calls("GET", "/users/$A").size)
        assertEquals(2, server.calls("GET", "/users/$B").size)
    }

    @Test
    fun `a remembered name needs no request and replaces the old one`() = net {
        server.answer = ::profile
        names.remember(A, "Known")
        assertEquals(mapOf(A to "Known"), names.resolve(listOf(A)))
        names.remember(A, "Renamed")
        assertEquals(mapOf(A to "Renamed"), names.resolve(listOf(A)))
        assertTrue(server.seen.isEmpty())
    }

    private companion object {
        const val A = "aaaaaaaa-1111-4111-8111-111111111111"
        const val B = "bbbbbbbb-2222-4222-8222-222222222222"
    }
}

/** Answers by path and remembers every request. */
private class NamesServer : Dispatcher() {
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

/** Real time, as the code under test may have timeouts of its own around real connections. */
private fun net(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }

private suspend fun eventually(check: () -> Boolean) {
    while (!check()) delay(10)
}
