package app.watify.core.network

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * NET7–NET11 w docs/mobile-spec.md. Klient bez AuthInterceptor (zwykły OkHttpClient), żeby
 * sprawdzać wyłącznie [apiCall] na wygenerowanym kliencie Retrofit.
 */
class ApiCallTest {
    private lateinit var server: MockWebServer
    private lateinit var api: WatifyApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = createApi(server.url("/").toString(), OkHttpClient())
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `NET7 2xx z poprawnym JSON daje Success z obiektem`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingPage(listOf(Fixtures.recordingOut(title = "Pierwsze")), total = 7, offset = 0),
            ),
        )

        val result = apiCall { api.recordings.listRecordingsRecordingsGet(20, 0) }

        assertTrue("oczekiwano Success, jest $result", result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        assertEquals(7, page.total)
        assertEquals(1, page.items.size)
        assertEquals("Pierwsze", page.items[0].title)
        assertEquals(Fixtures.REC_ID, page.items[0].id.toString())
    }

    @Test
    fun `NET8 4xx i 5xx dają Failure Http z surową treścią`() = runTest {
        val body404 = """{"detail":"Recording not found"}"""
        server.enqueue(Fixtures.json(404, body404))
        val body500 = "<html>Internal Server Error</html>"
        server.enqueue(MockResponse.Builder().code(500).addHeader("Content-Type", "text/html").body(body500).build())

        assertEquals(
            ApiResult.Failure(ApiFailure.Http(404, body404)),
            apiCall { api.auth.meAuthMeGet() },
        )
        assertEquals(
            ApiResult.Failure(ApiFailure.Http(500, body500)),
            apiCall { api.auth.meAuthMeGet() },
        )
    }

    @Test
    fun `NET8 pusta treść błędu daje body null`() = runTest {
        server.enqueue(Fixtures.empty(503))

        assertEquals(
            ApiResult.Failure(ApiFailure.Http(503, null)),
            apiCall { api.auth.meAuthMeGet() },
        )
    }

    @Test
    fun `NET9 serwer zamknięty daje Failure Network`() = runTest {
        val dead = MockWebServer()
        dead.start()
        val deadApi = createApi(dead.url("/").toString(), OkHttpClient())
        dead.close()

        assertEquals(
            ApiResult.Failure(ApiFailure.Network),
            apiCall { deadApi.recordings.listRecordingsRecordingsGet(20, 0) },
        )
    }

    @Test
    fun `NET9 zerwane połączenie daje Failure Network`() = runTest {
        // Kilka kopii — OkHttp może ponowić żądanie po zerwanym połączeniu.
        repeat(3) {
            server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        }

        assertEquals(
            ApiResult.Failure(ApiFailure.Network),
            apiCall { api.recordings.listRecordingsRecordingsGet(20, 0) },
        )
    }

    @Test
    fun `NET10 2xx z niepoprawnym JSON daje Failure Unexpected`() = runTest {
        server.enqueue(Fixtures.json(200, """{"items": [ nie json"""))

        val result = apiCall { api.recordings.listRecordingsRecordingsGet(20, 0) }

        assertTrue("oczekiwano Unexpected, jest $result", (result as? ApiResult.Failure)?.failure is ApiFailure.Unexpected)
    }

    @Test
    fun `NET11 204 dla Response Unit daje Success Unit`() = runTest {
        server.enqueue(Fixtures.empty(204))

        assertEquals(ApiResult.Success(Unit), apiCall { api.auth.logoutAuthLogoutPost() })
    }
}
