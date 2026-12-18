package app.watify.data.upload

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.core.session.StoredSession
import app.watify.core.session.Tokens
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One PUT to a presigned URL: U4. */
class OkHttpStoragePutTest {
    private val server = StorageServer()
    private val session = FakeSessionStore(StoredSession(Tokens("a1", "r1")))
    private val storage = OkHttpStoragePut(server.network(session).storageClient)

    @After
    fun tearDown() = server.stop()

    private val bytes = ByteArray(100_000) { (it % 251).toByte() }

    private fun content(type: String = "audio/mpeg") = UploadContent(type, bytes.size.toLong()) { ByteArrayInputStream(bytes) }

    private fun target(vararg headers: Pair<String, String>) =
        PresignedPut(server.web.url("/bucket/key%2Fa?X-Sig=a%2Fb%3D&X-Date=1").toString(), mapOf(*headers))

    @Test
    fun `the bytes arrive with the given headers and a length`() = net {
        server.answer = { Fixtures.empty(200) }
        val result = storage.put(target("Content-Type" to "audio/mpeg", "x-amz-meta-a" to "b"), content()) {}
        assertEquals(ApiResult.Success(Unit), result)
        val request = server.seen.single()
        assertEquals("PUT", request.method)
        assertEquals(listOf("audio/mpeg"), request.headers.values("Content-Type"))
        assertEquals(listOf("b"), request.headers.values("x-amz-meta-a"))
        assertEquals("100000", request.headers["Content-Length"])
        assertNull(request.headers["Transfer-Encoding"])
        assertArrayEquals(bytes, request.body!!.toByteArray())
    }

    @Test
    fun `the signed address is not changed`() = net {
        server.answer = { Fixtures.empty(200) }
        storage.put(target(), content()) {}
        val url = server.seen.single().url
        assertEquals("/bucket/key%2Fa", url.encodedPath)
        assertEquals("X-Sig=a%2Fb%3D&X-Date=1", url.encodedQuery)
    }

    @Test
    fun `the token and the client header are never sent`() = net {
        server.answer = { Fixtures.empty(200) }
        storage.put(target("Content-Type" to "audio/mpeg"), content()) {}
        val request = server.seen.single()
        assertNull(request.headers["Authorization"])
        assertNull(request.headers["X-Client"])
        assertNull(request.headers["X-Client-Version"])
    }

    @Test
    fun `the content type of the answer wins over the one of the file`() = net {
        server.answer = { Fixtures.empty(200) }
        storage.put(target("Content-Type" to "audio/wav"), content("audio/x-wav")) {}
        assertEquals(listOf("audio/wav"), server.seen.single().headers.values("Content-Type"))
    }

    @Test
    fun `a refusal and a lost network are failures`() = net {
        server.answer = { Fixtures.empty(403) }
        val refused = storage.put(target(), content()) {}
        assertEquals(403, ((refused as ApiResult.Failure).failure as ApiFailure.Http).status)
        val address = target()
        server.stop()
        assertEquals(ApiResult.Failure(ApiFailure.Network), storage.put(address, content()) {})
    }
}

/** Answers by path and remembers every request. */
private class StorageServer : Dispatcher() {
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
