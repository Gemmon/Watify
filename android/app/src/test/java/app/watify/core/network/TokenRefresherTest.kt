package app.watify.core.network

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.session.StoredSession
import app.watify.core.session.Tokens
import app.watify.core.session.User
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The refresher on its own: S4, S6 and S8. */
class TokenRefresherTest {
    private val store = FakeSessionStore(StoredSession(Tokens("old", "r-old"), USER))
    private val sent = CopyOnWriteArrayList<String>()

    private fun answering(result: ApiResult<Tokens>) = TokenRefresher(store) { sent += it; result }

    @Test
    fun `a refresh answered 400 ends the session`() = net {
        assertNull(answering(ApiResult.Failure(ApiFailure.Http(400, null))).accessAfter("old"))
        assertNull(store.persisted)
    }

    @Test
    fun `a refresh that fails with 429 or without a network keeps the tokens`() = net {
        for (failure in listOf(ApiFailure.Http(429, null), ApiFailure.Network)) {
            assertNull("$failure", answering(ApiResult.Failure(failure)).accessAfter("old"))
            assertEquals("$failure", Tokens("old", "r-old"), store.persisted?.tokens)
        }
    }

    @Test
    fun `a refresh that finishes after a logout does not bring the session back`() = net {
        val gated = Gated()
        val access = async { gated.refresher.accessAfter("old") }
        gated.started.await()
        store.clear()
        gated.answer.complete(ApiResult.Success(Tokens("new", "r-new")))
        assertNull(access.await())
        assertNull(store.persisted)
    }

    @Test
    fun `a refresh that finishes after another sign-in leaves the newer session`() = net {
        val gated = Gated()
        val access = async { gated.refresher.accessAfter("old") }
        gated.started.await()
        store.save(OTHER)
        gated.answer.complete(ApiResult.Success(Tokens("new", "r-new")))
        access.await()
        assertEquals(OTHER, store.persisted)
    }

    @Test
    fun `a refused refresh that finishes after another sign-in does not end the newer session`() = net {
        val gated = Gated()
        val access = async { gated.refresher.accessAfter("old") }
        gated.started.await()
        store.save(OTHER)
        gated.answer.complete(ApiResult.Failure(ApiFailure.Http(401, null)))
        access.await()
        assertEquals(OTHER, store.persisted)
    }

    @Test
    fun `withoutRefresh waits for a running refresh and then sees the new pair`() = net {
        val gated = Gated()
        val access = async { gated.refresher.accessAfter("old") }
        gated.started.await()
        val seen = async { gated.refresher.withoutRefresh { store.session.value?.tokens } }
        delay(50)
        assertFalse(seen.isCompleted)
        gated.answer.complete(ApiResult.Success(Tokens("new", "r-new")))
        assertEquals("new", access.await())
        assertEquals(Tokens("new", "r-new"), seen.await())
    }

    private inner class Gated {
        val started = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<ApiResult<Tokens>>()
        val refresher = TokenRefresher(store) {
            started.complete(Unit)
            answer.await()
        }
    }

    private companion object {
        val USER = User(Fixtures.USER_ID, "jan@example.com", "Jan")
        val OTHER = StoredSession(Tokens("other", "r-other"), User(Fixtures.OWNER_ID, "eve@example.com", "Eve"))
    }
}

/** Real time, as the code under test may have timeouts of its own around real connections. */
private fun net(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }
