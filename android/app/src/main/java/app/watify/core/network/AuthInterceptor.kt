package app.watify.core.network

import app.watify.core.session.SessionStore
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Dokłada `Authorization: Bearer <token>`, gdy jest token. Odpowiedź 401 na żądanie wysłane
 * z BIEŻĄCYM tokenem czyści sesję (nowszego tokenu nie rusza) — NET w docs/mobile-spec.md.
 */
class AuthInterceptor(private val sessionStore: SessionStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        // Token zapamiętany na czas żądania — 401 unieważnia właśnie ten, nie nowszy.
        val token = sessionStore.token.value
        val request = if (token != null) {
            chain.request().newBuilder().header("Authorization", "Bearer $token").build()
        } else {
            chain.request()
        }
        val response = chain.proceed(request)
        if (response.code == 401 && token != null) {
            // Wątek OkHttp (nie główny) — krótkie blokowanie jest tu dopuszczalne.
            runBlocking { sessionStore.clearIfCurrent(token) }
        }
        return response
    }
}
