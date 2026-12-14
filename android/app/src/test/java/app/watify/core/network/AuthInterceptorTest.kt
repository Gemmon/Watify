package app.watify.core.network

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** NET1–NET6 w docs/mobile-spec.md (AuthInterceptor na pełnym stosie OkHttp + Retrofit). */
class AuthInterceptorTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun api(store: FakeSessionStore): WatifyApi =
        createApi(server.url("/").toString(), createOkHttpClient(store))

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    private val emptyPage = Fixtures.recordingPage(emptyList(), total = 0)

    @Test
    fun `NET1 brak tokenu - żądanie bez nagłówka Authorization`() = runTest {
        val store = FakeSessionStore(persisted = null)
        server.enqueue(Fixtures.json(200, emptyPage))

        apiCall { api(store).recordings.listRecordingsRecordingsGet(20, 0) }

        assertNull(take().headers["Authorization"])
    }

    @Test
    fun `NET2 token abc - nagłówek Bearer na każdym żądaniu, także publicznym`() = runTest {
        val store = FakeSessionStore(persisted = "abc")
        val api = api(store)
        server.enqueue(Fixtures.json(200, emptyPage))
        server.enqueue(Fixtures.json(200, Fixtures.userMe()))

        apiCall { api.recordings.listRecordingsRecordingsGet(20, 0) } // publiczne
        apiCall { api.auth.meAuthMeGet() } // wymagające logowania

        assertEquals("Bearer abc", take().headers["Authorization"])
        assertEquals("Bearer abc", take().headers["Authorization"])
    }

    @Test
    fun `NET3 401 na żądanie z bieżącym tokenem czyści magazyn i zwraca 401`() = runTest {
        val store = FakeSessionStore(persisted = "abc")
        val body = """{"detail":"Session expired or invalid"}"""
        server.enqueue(Fixtures.json(401, body))

        val result = apiCall { api(store).auth.meAuthMeGet() }

        assertEquals(ApiResult.Failure(ApiFailure.Http(401, body)), result)
        assertEquals("Bearer abc", take().headers["Authorization"])
        assertNull(store.token.value)
        assertNull(store.persisted)
    }

    @Test
    fun `NET4 401 na żądanie ze starym tokenem nie rusza nowego zapisanego w trakcie`() = runTest {
        val store = FakeSessionStore(persisted = "stary")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // W trakcie żądania (zanim przyjdzie odpowiedź) aplikacja zapisuje nowy token.
                store.setFromOutside("nowy")
                return Fixtures.json(401, """{"detail":"Session expired or invalid"}""")
            }
        }

        val result = apiCall { api(store).auth.meAuthMeGet() }

        assertEquals(401, ((result as ApiResult.Failure).failure as ApiFailure.Http).status)
        assertEquals("Bearer stary", take().headers["Authorization"])
        assertEquals("nowy", store.token.value)
        assertEquals("nowy", store.persisted)
    }

    @Test
    fun `NET5 401 na żądanie bez tokenu nie rusza magazynu`() = runTest {
        val store = FakeSessionStore(persisted = null)
        val body = """{"detail":"Invalid email or password"}"""
        server.enqueue(Fixtures.json(401, body))

        val result = apiCall {
            api(store).auth.loginAuthLoginPost(
                app.watify.api.models.LoginIn(email = "jan@example.com", password = "zle-haslo"),
            )
        }

        assertEquals(ApiResult.Failure(ApiFailure.Http(401, body)), result)
        assertNull(take().headers["Authorization"])
        assertEquals(0, store.mutations)
        assertEquals(0, store.clearCalls)
        assertNull(store.token.value)
    }

    @Test
    fun `NET6 403 404 500 z tokenem - token zostaje`() = runTest {
        val store = FakeSessionStore(persisted = "abc")
        val api = api(store)
        server.enqueue(Fixtures.json(403, """{"detail":"Forbidden"}"""))
        server.enqueue(Fixtures.json(404, """{"detail":"Recording not found"}"""))
        server.enqueue(Fixtures.json(500, """{"detail":"boom"}"""))

        for (expected in listOf(403, 404, 500)) {
            val result = apiCall { api.auth.meAuthMeGet() }
            assertEquals(expected, ((result as ApiResult.Failure).failure as ApiFailure.Http).status)
            assertEquals("abc", store.token.value)
            assertEquals("abc", store.persisted)
        }
        assertEquals(0, store.mutations)
    }
}
