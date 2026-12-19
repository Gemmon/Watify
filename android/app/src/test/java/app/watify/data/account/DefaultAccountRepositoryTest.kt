package app.watify.data.account

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sign-in and the session: S9 to S12. */
class DefaultAccountRepositoryTest {
    private val server = AccountServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
        server.stop()
    }

    private fun repository(store: SessionStore, language: String = "en"): DefaultAccountRepository {
        val network = server.network(store)
        return DefaultAccountRepository(network.api, store, network.refresher, scope) { language }
    }

    private suspend fun DefaultAccountRepository.awaitUser(check: (User) -> Boolean = { true }): User =
        (session.first { it is SessionState.LoggedIn && check(it.user) } as SessionState.LoggedIn).user

    private suspend fun DefaultAccountRepository.awaitGuest() = session.first { it == SessionState.Guest }

    @Test
    fun `the session is loading until it is restored and then a guest without tokens`() = net {
        val repository = repository(FakeSessionStore())
        assertEquals(SessionState.Loading, repository.session.value)
        repository.restore()
        repository.awaitGuest()
        assertTrue(server.seen.isEmpty())
    }

    @Test
    fun `stored tokens sign in at once and then the user is updated`() = net {
        val letMeGo = CountDownLatch(1)
        server.answer = {
            letMeGo.await(10, TimeUnit.SECONDS)
            Fixtures.json(200, me(name = "Jan Renamed", avatar = "http://s/av"))
        }
        val store = FakeSessionStore(STORED, loaded = false)
        val repository = repository(store)
        val restoring = launch { repository.restore() }
        assertEquals(USER, repository.awaitUser())
        letMeGo.countDown()
        restoring.join()
        assertEquals("Jan Renamed", repository.awaitUser { it.displayName == "Jan Renamed" }.displayName)
        assertEquals("Jan Renamed", store.persisted?.user?.displayName)
        assertEquals("http://s/av", store.persisted?.user?.avatarUrl)
        assertEquals("Bearer a1", server.calls("GET", "/me").first().headers["Authorization"])
    }

    @Test
    fun `no network at start keeps the session`() = net {
        val store = FakeSessionStore(STORED, loaded = false)
        val repository = repository(store)
        server.stop()
        repository.restore()
        assertEquals(USER, repository.awaitUser())
        assertEquals(STORED, store.persisted)
    }

    @Test
    fun `a refused refresh at start ends the session`() = net {
        server.answer = { Fixtures.empty(401) }
        val store = FakeSessionStore(STORED, loaded = false)
        val repository = repository(store)
        repository.restore()
        repository.awaitGuest()
        assertNull(store.persisted)
    }

    @Test
    fun `login stores the pair, reads the user and only then is signed in`() = net {
        val store = FakeSessionStore()
        val repository = repository(store)
        repository.restore()
        val atMe = CopyOnWriteArrayList<Pair<Tokens?, SessionState>>()
        server.answer = { request ->
            when (request.route) {
                "POST /auth/login" -> Fixtures.json(200, Fixtures.tokens("a1", "r1"))
                "GET /me" -> {
                    atMe += store.persisted?.tokens to repository.session.value
                    Fixtures.json(200, me(role = "admin", termsAccepted = false))
                }
                else -> Fixtures.empty(404)
            }
        }
        val result = repository.login("jan@example.com", "secret password")
        val expected = User(Fixtures.USER_ID, "jan@example.com", "Jan", isAdmin = true, termsAccepted = false)
        assertEquals(ApiResult.Success(expected), result)
        assertEquals(expected, repository.awaitUser())
        assertEquals(StoredSession(Tokens("a1", "r1"), expected), store.persisted)

        assertEquals(Tokens("a1", "r1"), atMe.single().first)
        assertFalse("signed in before GET me", atMe.single().second is SessionState.LoggedIn)
        val sent = server.calls("POST", "/auth/login").single().json()
        assertEquals("jan@example.com", sent.str("email"))
        assertEquals("secret password", sent.str("password"))
        assertEquals("Bearer a1", server.calls("GET", "/me").single().headers["Authorization"])
    }

    @Test
    fun `a login whose user cannot be read clears the tokens and returns the failure`() = net {
        server.answer = { request ->
            if (request.route == "POST /auth/login") Fixtures.json(200, Fixtures.tokens("a1", "r1")) else Fixtures.empty(503)
        }
        val store = FakeSessionStore()
        val repository = repository(store)
        repository.restore()
        assertEquals(ApiResult.Failure(ApiFailure.Http(503, null)), repository.login("jan@example.com", "secret"))
        assertNull(store.persisted)
        repository.awaitGuest()
    }

    @Test
    fun `the Google client id is given only while Google sign-in is on`() = net {
        val repository = repository(FakeSessionStore())
        server.answer = { Fixtures.json(200, """{"enabled":true,"server_client_id":"web.apps.googleusercontent.com"}""") }
        assertEquals(ApiResult.Success("web.apps.googleusercontent.com"), repository.googleServerClientId())
        server.answer = { Fixtures.json(200, """{"enabled":false,"server_client_id":"web.apps.googleusercontent.com"}""") }
        assertEquals(ApiResult.Success(null), repository.googleServerClientId())
        server.answer = { Fixtures.json(200, """{"enabled":false,"server_client_id":null}""") }
        assertEquals(ApiResult.Success(null), repository.googleServerClientId())
    }

    @Test
    fun `Google sign-in posts the ID token as Android, stores the pair and reads the user`() = net {
        val store = FakeSessionStore()
        val repository = repository(store)
        repository.restore()
        server.answer = { request ->
            when (request.route) {
                "POST /auth/google/token" -> Fixtures.json(
                    200,
                    """{"access_token":"a1","expires_in":900,"new_account":true,"refresh_token":"r1","token_type":"bearer"}""",
                )
                "GET /me" -> Fixtures.json(200, me(termsAccepted = false))
                else -> Fixtures.empty(404)
            }
        }
        val result = repository.loginWithGoogle("google-id-token")
        val expected = USER.copy(termsAccepted = false)
        assertEquals(ApiResult.Success(expected), result)
        assertEquals(expected, repository.awaitUser())
        assertEquals(StoredSession(Tokens("a1", "r1"), expected), store.persisted)
        val sent = server.calls("POST", "/auth/google/token").single()
        assertEquals("google-id-token", sent.json().str("id_token"))
        assertEquals("android", sent.headers["X-Client"])
    }

    @Test
    fun `a refused Google token leaves no session`() = net {
        val problem = """{"type":"https://watify.app/problems/google-token-invalid","title":"Google token invalid","status":401}"""
        server.answer = { Fixtures.json(401, problem) }
        val store = FakeSessionStore()
        val repository = repository(store)
        repository.restore()
        val result = repository.loginWithGoogle("bad")
        assertTrue(result is ApiResult.Failure && (result.failure as ApiFailure.Http).status == 401)
        assertNull(store.persisted)
        repository.awaitGuest()
    }

    @Test
    fun `logout sends the refresh token and clears the session`() = net {
        val (repository, store) = signedIn()
        server.answer = { Fixtures.empty(204) }
        repository.logout()
        assertEquals("r1", server.calls("POST", "/auth/logout").single().json().str("refresh_token"))
        assertNull(store.persisted)
        repository.awaitGuest()
    }

    @Test
    fun `logout clears the session also without a network`() = net {
        val (repository, store) = signedIn()
        server.stop()
        repository.logout()
        assertNull(store.persisted)
        repository.awaitGuest()
    }

    @Test
    fun `register sends the accepted terms version and app language and does not sign in`() = net {
        server.answer = { request ->
            when (request.route) {
                "GET /auth/terms" -> Fixtures.json(200, """{"published_at":"${Fixtures.AT}","version":"2026-02"}""")
                "POST /auth/register" -> Fixtures.json(202, """{"message":"Check your email"}""")
                else -> Fixtures.empty(404)
            }
        }
        val store = FakeSessionStore()
        val repository = repository(store, language = "pl")
        repository.restore()
        val version = (repository.currentTermsVersion() as ApiResult.Success).value
        assertEquals("2026-02", version)
        assertEquals(ApiResult.Success(Unit), repository.register("jan@example.com", "long password", "Jan", version))
        val sent = server.calls("POST", "/auth/register").single().json()
        assertEquals("jan@example.com", sent.str("email"))
        assertEquals("long password", sent.str("password"))
        assertEquals("Jan", sent.str("display_name"))
        assertEquals("2026-02", sent.str("terms_version"))
        assertEquals("pl", sent.str("locale"))
        assertNull(store.persisted)
        assertEquals(SessionState.Guest, repository.session.value)
    }

    private suspend fun signedIn(): Pair<DefaultAccountRepository, FakeSessionStore> {
        server.answer = { if (it.route == "GET /me") Fixtures.json(200, me()) else Fixtures.empty(204) }
        val store = FakeSessionStore(STORED, loaded = false)
        val repository = repository(store)
        repository.restore()
        repository.awaitUser()
        return repository to store
    }

    private fun me(name: String = "Jan", role: String = "user", termsAccepted: Boolean = true, avatar: String? = null) =
        """{"avatar_url":${avatar?.let { "\"$it\"" }},"avatar_url_expires_at":null,"bio":null,"created_at":"${Fixtures.AT}",""" +
            """"display_name":"$name","email":"jan@example.com","email_verified":true,"has_password":true,""" +
            """"id":"${Fixtures.USER_ID}","role":"$role","locale":null,"terms_accepted":$termsAccepted,"upload_banned":false}"""

    private companion object {
        val USER = User(Fixtures.USER_ID, "jan@example.com", "Jan")
        val STORED = StoredSession(Tokens("a1", "r1"), USER)
    }
}

/** Answers by path and remembers every request. */
private class AccountServer : Dispatcher() {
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
