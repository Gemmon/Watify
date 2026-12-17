package app.watify.data.profile

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.core.session.StoredSession
import app.watify.core.session.Tokens
import app.watify.core.session.User
import app.watify.data.account.DefaultAccountRepository
import app.watify.data.account.SessionState
import app.watify.data.upload.PresignedPut
import app.watify.data.upload.StoragePut
import app.watify.data.upload.UploadContent
import app.watify.data.users.CachedUserNames
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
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

/** The user's own account: S13, C5 and C6. */
class DefaultProfileRepositoryTest {
    private val server = ProfileServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val store = FakeSessionStore(StoredSession(Tokens("a1", "r1"), USER))
    private val network = server.network(store)
    private val account = DefaultAccountRepository(network.api, store, network.refresher, scope)
    private val names = CachedUserNames(network.api.follows, scope)
    private val storage = RecordingStorage()
    private val profile =
        DefaultProfileRepository(network.api, store, network.refresher, account, names, storage)

    @After
    fun tearDown() {
        scope.cancel()
        server.stop()
    }

    private fun answerMe(name: String = "Jan", bio: String? = "Hi") {
        server.answer = { if (it.url.encodedPath == "/me") Fixtures.json(200, me(name, bio)) else Fixtures.empty(404) }
    }

    @Test
    fun `a new name is sent without the bio`() = net {
        answerMe(name = "Janek")
        val updated = (profile.update(PROFILE, "Janek", "Hi") as ApiResult.Success).value
        assertEquals("Janek", updated.displayName)
        val sent = server.calls("PATCH", "/me").single().json()
        assertEquals(setOf("display_name"), sent.keys)
        assertEquals("Janek", sent.str("display_name"))
    }

    @Test
    fun `an empty bio is cleared with null`() = net {
        answerMe(bio = null)
        val updated = (profile.update(PROFILE, "Jan", "") as ApiResult.Success).value
        assertNull(updated.bio)
        val sent = server.calls("PATCH", "/me").single().json()
        assertEquals(setOf("bio"), sent.keys)
        assertEquals(JsonNull, sent["bio"])
    }

    @Test
    fun `without changes no field is sent`() = net {
        answerMe()
        assertTrue(profile.update(PROFILE, "Jan", "Hi") is ApiResult.Success)
        assertTrue(server.calls("PATCH", "/me").all { it.json().isEmpty() })
    }

    @Test
    fun `clearing the avatar sends only a null avatar`() = net {
        answerMe()
        assertTrue(profile.clearAvatar() is ApiResult.Success)
        val sent = server.calls("PATCH", "/me").single().json()
        assertEquals(setOf("avatar_id"), sent.keys)
        assertEquals(JsonNull, sent["avatar_id"])
    }

    @Test
    fun `a new avatar is uploaded first and then set`() = net {
        answerAvatar()
        assertTrue(profile.setAvatar(IMAGE) is ApiResult.Success)
        assertEquals("image/png", server.calls("POST", "/me/avatar").single().json().str("content_type"))
        assertEquals(
            listOf(PresignedPut("http://storage/avatar?sig=1", mapOf("Content-Type" to "image/png", "x-a" to "b"))),
            storage.targets.toList(),
        )
        assertEquals("PATCH was sent before the image", 0, storage.patchesAtPut)
        val sent = server.calls("PATCH", "/me").single().json()
        assertEquals(setOf("avatar_id"), sent.keys)
        assertEquals("av-1", sent.str("avatar_id"))
    }

    @Test
    fun `an avatar that did not upload is not set`() = net {
        answerAvatar()
        storage.result = ApiResult.Failure(ApiFailure.Network)
        assertEquals(ApiResult.Failure(ApiFailure.Network), profile.setAvatar(IMAGE))
        assertEquals(0, server.calls("PATCH", "/me").size)
    }

    @Test
    fun `a new password replaces the stored pair and keeps the user`() = net {
        server.answer = { Fixtures.json(200, Fixtures.tokens("a2", "r2")) }
        assertEquals(ApiResult.Success(Unit), profile.changePassword("old secret", "new secret"))
        assertEquals(StoredSession(Tokens("a2", "r2"), USER), store.persisted)
        val sent = server.calls("POST", "/me/password").single().json()
        assertEquals("old secret", sent.str("current_password"))
        assertEquals("new secret", sent.str("new_password"))
    }

    @Test
    fun `deleting the account sends the password and ends the session`() = net {
        answerMe()
        account.restore()
        server.answer = {
            if (it.method == "DELETE") Fixtures.json(202, """{"message":"Scheduled","status":"scheduled"}""") else Fixtures.empty(401)
        }
        assertEquals(ApiResult.Success(Unit), profile.deleteAccount("secret"))
        assertEquals("secret", server.calls("DELETE", "/me").single().json().str("password"))
        assertNull(store.persisted)
        account.session.first { it == SessionState.Guest }
    }

    private fun answerAvatar() {
        server.answer = { request ->
            if (request.route == "POST /me/avatar") {
                Fixtures.json(
                    200,
                    """{"avatar_id":"av-1","upload":{"expires_at":"2099-01-01T00:00:00Z","headers":{"Content-Type":"image/png",""" +
                        """"x-a":"b"},"method":"PUT","url":"http://storage/avatar?sig=1"}}""",
                )
            } else {
                Fixtures.json(200, me("Jan", "Hi"))
            }
        }
    }

    private fun me(name: String, bio: String?) =
        """{"avatar_url":"http://s/av","avatar_url_expires_at":"${Fixtures.AT}","bio":${bio?.let { "\"$it\"" }},""" +
            """"created_at":"${Fixtures.AT}","display_name":"$name","email":"jan@example.com","email_verified":true,""" +
            """"has_password":true,"id":"${Fixtures.USER_ID}","role":"user","locale":null,"terms_accepted":true,"upload_banned":false}"""

    private inner class RecordingStorage : StoragePut {
        val targets = CopyOnWriteArrayList<PresignedPut>()
        var result: ApiResult<Unit> = ApiResult.Success(Unit)
        var patchesAtPut = -1

        override suspend fun put(target: PresignedPut, content: UploadContent, onSent: (bytes: Long) -> Unit): ApiResult<Unit> {
            targets += target
            patchesAtPut = server.calls("PATCH", "/me").size
            return result
        }
    }

    private companion object {
        val USER = User(Fixtures.USER_ID, "jan@example.com", "Jan")
        val PROFILE = OwnProfile(
            Fixtures.USER_ID, "jan@example.com", "Jan", "Hi", "http://s/av", hasPassword = true, uploadBanned = false,
        )
        val IMAGE = UploadContent("image/png", 3) { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
    }
}

/** Answers by path and remembers every request. */
private class ProfileServer : Dispatcher() {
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
