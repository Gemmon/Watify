package app.watify.core.network

import app.watify.core.session.SessionStore
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** Marks every request as coming from the Android app, so refresh tokens travel in JSON (D-022). */
object ClientHeaderInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request().newBuilder().header("X-Client", "android").build())
}

/**
 * Adds the access token, and after a 401 repeats the request once with a fresh one
 * (S1, S3, S7 in docs/mobile/android-contract.md).
 */
class AuthInterceptor(
    private val store: SessionStore,
    private val refresher: TokenRefresher,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val access = store.session.value?.tokens?.access
        if (access == null || request.isAuthCall()) return chain.proceed(request)

        val response = chain.proceed(request.withToken(access))
        if (response.code != 401) return response
        // An OkHttp thread, never the main one, so blocking here is fine.
        val fresh = runBlocking { refresher.accessAfter(access) } ?: return response
        response.close()
        return chain.proceed(request.withToken(fresh))
    }

    /** `…/auth/login` and the rest of `/auth/…`, also behind the `/api` prefix of production. */
    private fun Request.isAuthCall(): Boolean {
        val path = url.pathSegments.dropWhile { it == "api" }
        return path.firstOrNull() == "auth"
    }

    private fun Request.withToken(token: String): Request =
        newBuilder().header("Authorization", "Bearer $token").build()
}
