package app.watify.data.social

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.data.users.UserNames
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Liked tracks: T2 and T3. */
class DefaultLikesRepositoryTest {
    private val server = LikesServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val user = MutableStateFlow<String?>(Fixtures.USER_ID)
    private val names = UserNames { ids -> ids.associateWith { "Artist" } }
    private val likes by lazy { DefaultLikesRepository(server.network().api.engagement, names, user, scope) }

    @After
    fun tearDown() {
        scope.cancel()
        server.stop()
    }

    private fun liked(vararg ids: String, next: String? = null) = Fixtures.json(
        200,
        Fixtures.page(ids.map { """{"liked_at":"${Fixtures.AT}","track":${Fixtures.track(id = it)}}""" }, next),
    )

    private suspend fun loadedWith(vararg ids: String) {
        server.answer = { liked(*ids) }
        assertEquals(ApiResult.Success(Unit), likes.ensureLoaded())
        assertEquals(ids.toSet(), likes.likedIds.value)
    }

    @Test
    fun `all pages are read by 100 and only once`() = net {
        server.answer = { if (it.url.queryParameter("cursor") == null) liked(T1, next = "c2") else liked(T2) }
        assertNull(likes.likedIds.value)
        assertEquals(ApiResult.Success(Unit), likes.ensureLoaded())
        assertEquals(setOf(T1, T2), likes.likedIds.value)
        assertEquals(ApiResult.Success(Unit), likes.ensureLoaded())
        val calls = server.calls("GET", "/me/likes")
        assertEquals(listOf(null, "c2"), calls.map { it.url.queryParameter("cursor") })
        assertEquals(listOf("100", "100"), calls.map { it.url.queryParameter("limit") })
    }

    @Test
    fun `at most 20 pages are read`() = net {
        server.answer = { liked(T1, next = "c${server.seen.size}") }
        likes.ensureLoaded()
        assertEquals(20, server.seen.size)
    }

    @Test
    fun `a failed read leaves the state unknown and can be tried again`() = net {
        server.answer = { if (it.url.queryParameter("cursor") == null) liked(T1, next = "c2") else Fixtures.empty(503) }
        assertEquals(ApiResult.Failure(ApiFailure.Http(503, null)), likes.ensureLoaded())
        assertNull(likes.likedIds.value)
        loadedWith(T1)
    }

    @Test
    fun `a guest has no liked state and asks for none`() = net {
        user.value = null
        likes.ensureLoaded()
        assertNull(likes.likedIds.value)
        assertTrue(server.seen.isEmpty())
    }

    @Test
    fun `another session forgets the liked tracks and reads them again`() = net {
        loadedWith(T1)
        user.value = null
        likes.likedIds.first { it == null }
        user.value = Fixtures.OWNER_ID
        loadedWith(T2)
    }

    @Test
    fun `a like shows at once and stays`() = net {
        loadedWith(T1)
        val letGo = CountDownLatch(1)
        server.answer = { letGo.await(10, TimeUnit.SECONDS); Fixtures.empty(204) }
        val liking = async { likes.setLiked(T2, true) }
        likes.likedIds.first { it == setOf(T1, T2) }
        assertFalse(liking.isCompleted)
        letGo.countDown()
        assertEquals(ApiResult.Success(Unit), liking.await())
        assertEquals(setOf(T1, T2), likes.likedIds.value)
        assertEquals(1, server.calls("PUT", "/tracks/$T2/like").size)
    }

    @Test
    fun `a failed like goes back`() = net {
        loadedWith(T1)
        server.answer = { Fixtures.empty(404) }
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), likes.setLiked(T2, true))
        assertEquals(setOf(T1), likes.likedIds.value)
    }

    @Test
    fun `a failed unlike goes back`() = net {
        loadedWith(T1)
        server.answer = { Fixtures.empty(500) }
        assertEquals(ApiResult.Failure(ApiFailure.Http(500, null)), likes.setLiked(T1, false))
        assertEquals(setOf(T1), likes.likedIds.value)
    }

    private companion object {
        const val T1 = Fixtures.TRACK_ID
        const val T2 = Fixtures.TRACK_ID_2
    }
}

/** Answers by path and remembers every request. */
private class LikesServer : Dispatcher() {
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
