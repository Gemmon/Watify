package app.watify.data.account

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.core.network.createApi
import app.watify.core.network.createOkHttpClient
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** SE1–SE13 w docs/mobile-spec.md — pełny stos: createApi + createOkHttpClient(fakeStore). */
class DefaultAccountRepositoryTest {
    private lateinit var server: MockWebServer

    private val user = User(id = Fixtures.USER_ID, email = "jan@example.com", displayName = "Jan K")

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

    private class Env(val store: FakeSessionStore, val api: WatifyApi, val repo: DefaultAccountRepository)

    /** Magazyn z zapisanym (jeszcze niewczytanym) tokenem [persisted], repozytorium w [scope]. */
    private fun env(scope: CoroutineScope, persisted: String? = null): Env {
        val store = FakeSessionStore(persisted = persisted, loaded = false)
        val api = api(store)
        return Env(store, api, DefaultAccountRepository(api.auth, store, scope))
    }

    /** Gość po restore(), potem udane logowanie tokenem [token]; zużywa oba żądania z kolejki. */
    private suspend fun TestScope.loggedIn(env: Env, token: String = "t1") {
        env.repo.restore()
        server.enqueue(Fixtures.json(200, Fixtures.authOut(token)))
        val result = env.repo.login("jan@example.com", "haslo1234")
        advanceUntilIdle()
        assertEquals(ApiResult.Success(user), result)
        assertEquals(SessionState.LoggedIn(user), env.repo.session.value)
        take() // POST /auth/login
    }

    @Test
    fun `SE1 stan początkowy Loading`() = runTest {
        val e = env(backgroundScope, persisted = "tok")
        assertEquals(SessionState.Loading, e.repo.session.value)
    }

    @Test
    fun `SE2 restore bez tokenu daje Guest bez żądań`() = runTest {
        val e = env(backgroundScope, persisted = null)

        e.repo.restore()
        advanceUntilIdle()

        assertEquals(SessionState.Guest, e.repo.session.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `SE3 restore z tokenem i auth me 200 daje LoggedIn`() = runTest {
        val e = env(backgroundScope, persisted = "tok")
        server.enqueue(Fixtures.json(200, Fixtures.userMe()))

        e.repo.restore()
        advanceUntilIdle()

        assertEquals(SessionState.LoggedIn(user), e.repo.session.value)
        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/auth/me", req.url.encodedPath)
        assertEquals("Bearer tok", req.headers["Authorization"])
    }

    @Test
    fun `SE4 restore z tokenem i auth me 401 daje Guest i czyści token`() = runTest {
        val e = env(backgroundScope, persisted = "tok")
        server.enqueue(Fixtures.json(401, """{"detail":"Session expired or invalid"}"""))

        e.repo.restore()
        advanceUntilIdle()

        assertEquals(SessionState.Guest, e.repo.session.value)
        assertNull(e.store.token.value)
        assertNull(e.store.persisted)
    }

    @Test
    fun `SE5 restore z tokenem i brak sieci daje Guest, token zachowany`() = runTest {
        val e = env(backgroundScope, persisted = "tok")
        server.close()

        e.repo.restore()
        advanceUntilIdle()

        assertEquals(SessionState.Guest, e.repo.session.value)
        assertEquals("tok", e.store.persisted)
        assertEquals(0, e.store.mutations)
    }

    @Test
    fun `SE5 restore z tokenem i 500 daje Guest, token zachowany`() = runTest {
        val e = env(backgroundScope, persisted = "tok")
        server.enqueue(Fixtures.json(500, """{"detail":"boom"}"""))

        e.repo.restore()
        advanceUntilIdle()

        assertEquals(SessionState.Guest, e.repo.session.value)
        assertEquals("tok", e.store.persisted)
        assertEquals(0, e.store.mutations)
    }

    @Test
    fun `SE6 login 200 zapisuje token i ustawia LoggedIn`() = runTest {
        val e = env(backgroundScope)
        e.repo.restore()
        server.enqueue(Fixtures.json(200, Fixtures.authOut("t1")))

        val result = e.repo.login("jan@example.com", "haslo1234")
        advanceUntilIdle()

        assertEquals(ApiResult.Success(user), result)
        assertEquals(SessionState.LoggedIn(user), e.repo.session.value)
        assertEquals("t1", e.store.token.value)
        assertEquals("t1", e.store.persisted)
        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/auth/login", req.url.encodedPath)
        assertEquals(
            buildJsonObject {
                put("email", JsonPrimitive("jan@example.com"))
                put("password", JsonPrimitive("haslo1234"))
            },
            Json.parseToJsonElement(requireNotNull(req.body).utf8()),
        )
    }

    @Test
    fun `SE7 login 401 zwraca Failure, sesja i token bez zmian`() = runTest {
        val e = env(backgroundScope)
        e.repo.restore()
        advanceUntilIdle()
        val body = """{"detail":"Invalid email or password"}"""
        server.enqueue(Fixtures.json(401, body))

        val result = e.repo.login("jan@example.com", "zle-haslo")
        advanceUntilIdle()

        assertEquals(ApiResult.Failure(ApiFailure.Http(401, body)), result)
        assertEquals(SessionState.Guest, e.repo.session.value)
        assertNull(e.store.token.value)
        assertEquals(0, e.store.mutations)
    }

    @Test
    fun `SE8 register 201 wysyła email password display_name i loguje`() = runTest {
        val e = env(backgroundScope)
        e.repo.restore()
        server.enqueue(Fixtures.json(201, Fixtures.authOut("t2")))

        val result = e.repo.register("jan@example.com", "haslo1234", "Jan K")
        advanceUntilIdle()

        assertEquals(ApiResult.Success(user), result)
        assertEquals(SessionState.LoggedIn(user), e.repo.session.value)
        assertEquals("t2", e.store.token.value)
        assertEquals("t2", e.store.persisted)
        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/auth/register", req.url.encodedPath)
        assertEquals(
            buildJsonObject {
                put("email", JsonPrimitive("jan@example.com"))
                put("password", JsonPrimitive("haslo1234"))
                put("display_name", JsonPrimitive("Jan K"))
            },
            Json.parseToJsonElement(requireNotNull(req.body).utf8()),
        )
    }

    @Test
    fun `SE9 register 409 zwraca Failure bez zmian sesji`() = runTest {
        val e = env(backgroundScope)
        e.repo.restore()
        advanceUntilIdle()
        val body = """{"detail":"Email already taken"}"""
        server.enqueue(Fixtures.json(409, body))

        val result = e.repo.register("jan@example.com", "haslo1234", "Jan K")
        advanceUntilIdle()

        assertEquals(ApiResult.Failure(ApiFailure.Http(409, body)), result)
        assertEquals(SessionState.Guest, e.repo.session.value)
        assertNull(e.store.token.value)
        assertEquals(0, e.store.mutations)
    }

    @Test
    fun `SE10 logout 204 wysyła bieżący token i czyści sesję`() = runTest {
        val e = env(backgroundScope)
        loggedIn(e, token = "t1")
        server.enqueue(Fixtures.empty(204))

        e.repo.logout()
        advanceUntilIdle()

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/auth/logout", req.url.encodedPath)
        assertEquals("Bearer t1", req.headers["Authorization"])
        assertNull(e.store.token.value)
        assertNull(e.store.persisted)
        assertEquals(SessionState.Guest, e.repo.session.value)
    }

    @Test
    fun `SE11 logout bez sieci - bez wyjątku, sesja wyczyszczona`() = runTest {
        val e = env(backgroundScope)
        loggedIn(e)
        server.close()

        e.repo.logout()
        advanceUntilIdle()

        assertNull(e.store.token.value)
        assertNull(e.store.persisted)
        assertEquals(SessionState.Guest, e.repo.session.value)
    }

    @Test
    fun `SE11 logout 401 - bez wyjątku, sesja wyczyszczona`() = runTest {
        val e = env(backgroundScope)
        loggedIn(e)
        server.enqueue(Fixtures.json(401, """{"detail":"Session expired or invalid"}"""))

        e.repo.logout()
        advanceUntilIdle()

        assertNull(e.store.token.value)
        assertNull(e.store.persisted)
        assertEquals(SessionState.Guest, e.repo.session.value)
    }

    @Test
    fun `SE11 logout 500 - bez wyjątku, sesja wyczyszczona`() = runTest {
        val e = env(backgroundScope)
        loggedIn(e)
        server.enqueue(Fixtures.json(500, """{"detail":"boom"}"""))

        e.repo.logout()
        advanceUntilIdle()

        assertNull(e.store.token.value)
        assertNull(e.store.persisted)
        assertEquals(SessionState.Guest, e.repo.session.value)
    }

    @Test
    fun `SE12 401 na innym żądaniu z bieżącym tokenem przełącza w Guest`() = runTest {
        val e = env(backgroundScope)
        loggedIn(e, token = "t1")
        server.enqueue(Fixtures.json(401, """{"detail":"Session expired or invalid"}"""))

        val result = apiCall { e.api.recordings.listRecordingsRecordingsGet(20, 0) }
        advanceUntilIdle()

        assertEquals(401, ((result as ApiResult.Failure).failure as ApiFailure.Http).status)
        assertEquals("Bearer t1", take().headers["Authorization"])
        assertEquals(SessionState.Guest, e.repo.session.value)
    }

    @Test
    fun `SE13 clear magazynu z zewnątrz przełącza w Guest`() = runTest {
        val e = env(backgroundScope)
        loggedIn(e)

        e.store.clear()
        // Kolektor repozytorium działa w backgroundScope, a advanceUntilIdle() nie czeka na zadania w tle.
        runCurrent()

        assertEquals(SessionState.Guest, e.repo.session.value)
    }
}
