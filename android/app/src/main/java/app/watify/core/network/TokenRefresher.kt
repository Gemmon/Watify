package app.watify.core.network

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.session.SessionStore
import app.watify.core.session.Tokens
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Swaps the token pair, one refresh at a time (S3 to S8 in docs/mobile/android-contract.md).
 * A refresh token works once and a replayed one signs the user out everywhere, so two parallel
 * refreshes with the same token must never happen.
 */
class TokenRefresher(
    private val store: SessionStore,
    /** `POST /auth/refresh`, on a client without [AuthInterceptor]. */
    private val refreshCall: suspend (refreshToken: String) -> ApiResult<Tokens>,
) {
    private val mutex = Mutex()

    /**
     * The access token to repeat a request with after a 401 on [failedAccess], or null when there
     * is none: the session ended, or the refresh did not work this time.
     */
    suspend fun accessAfter(failedAccess: String): String? = mutex.withLock {
        val current = store.session.value ?: return@withLock null
        // Someone else already refreshed while this request was waiting or on its way.
        if (current.tokens.access != failedAccess) return@withLock current.tokens.access
        val old = current.tokens.refresh
        when (val result = refreshCall(old)) {
            is ApiResult.Success -> {
                store.replaceTokens(old, result.value)
                store.session.value?.tokens?.access?.takeIf { it != failedAccess }
            }
            is ApiResult.Failure -> {
                val failure = result.failure
                if (failure is ApiFailure.Http && failure.status in ENDS_SESSION) store.clearIfCurrent(old)
                null
            }
        }
    }

    /** Runs [block] while no refresh is running, so it sees the pair the server knows (logout). */
    suspend fun <T> withoutRefresh(block: suspend () -> T): T = mutex.withLock { block() }

    private companion object {
        val ENDS_SESSION = setOf(400, 401)
    }
}
