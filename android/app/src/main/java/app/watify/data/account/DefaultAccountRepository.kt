package app.watify.data.account

import app.watify.api.apis.AuthApi
import app.watify.api.models.AuthOut
import app.watify.api.models.LoginIn
import app.watify.api.models.RegisterIn
import app.watify.api.models.UserMe
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.apiCall
import app.watify.core.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.Response
import java.io.IOException

/** SE1–SE14 w docs/mobile-spec.md. */
class DefaultAccountRepository(
    private val api: AuthApi,
    private val sessionStore: SessionStore,
    private val scope: CoroutineScope,
) : AccountRepository {
    private val _session = MutableStateFlow<SessionState>(SessionState.Loading)
    override val session: StateFlow<SessionState> = _session.asStateFlow()

    init {
        // Token zniknął (401 w interceptorze, clear() z zewnątrz) przy zalogowaniu → gość (SE12–SE13).
        // Obserwujemy parę (token, sesja), nie sam token: StateFlow scala wartości, więc szybkie
        // null → t1 → null (logowanie, potem clear()) wyglądałoby dla kolektora tokenu jak brak zmiany.
        scope.launch {
            combine(sessionStore.token, _session) { token, state -> token == null && state is SessionState.LoggedIn }
                .collect { lostToken ->
                    if (lostToken) {
                        _session.update {
                            if (it is SessionState.LoggedIn && sessionStore.token.value == null) SessionState.Guest else it
                        }
                    }
                }
        }
    }

    override suspend fun restore() {
        val token = sessionStore.load()
        if (token == null) {
            _session.value = SessionState.Guest
            return
        }
        when (val result = apiCall { api.meAuthMeGet() }) {
            is ApiResult.Success -> _session.value =
                // Token mógł zostać unieważniony w trakcie (inne żądanie z 401).
                if (sessionStore.token.value == token) SessionState.LoggedIn(result.value.toUser()) else SessionState.Guest
            is ApiResult.Failure -> {
                // 401 — token nieważny (interceptor już go czyści; tu dla pewności). Inne błędy — token zostaje.
                if ((result.failure as? ApiFailure.Http)?.status == 401) sessionStore.clearIfCurrent(token)
                _session.value = SessionState.Guest
            }
        }
    }

    override suspend fun login(email: String, password: String): ApiResult<User> =
        authenticate { api.loginAuthLoginPost(LoginIn(email = email, password = password)) }

    override suspend fun register(email: String, password: String, displayName: String): ApiResult<User> =
        authenticate {
            api.registerAuthRegisterPost(RegisterIn(email = email, password = password, displayName = displayName))
        }

    override suspend fun logout() {
        try {
            // Wynik ignorowany: lokalnie wylogowujemy zawsze (także bez sieci / przy 401 / 500).
            if (sessionStore.token.value != null) apiCall { api.logoutAuthLogoutPost() }
        } finally {
            withContext(NonCancellable) { sessionStore.clear() }
            _session.value = SessionState.Guest
        }
    }

    /** Wspólna ścieżka logowania i rejestracji: zapis tokenu i przejście w [SessionState.LoggedIn]. */
    private suspend fun authenticate(block: suspend () -> Response<AuthOut>): ApiResult<User> =
        when (val result = apiCall(block)) {
            is ApiResult.Success -> {
                val user = result.value.user.toUser()
                try {
                    sessionStore.save(result.value.token)
                } catch (e: IOException) {
                    // Nie udało się zapisać sesji — nie udajemy zalogowania.
                    return ApiResult.Failure(ApiFailure.Unexpected(e.message))
                }
                _session.value = SessionState.LoggedIn(user)
                ApiResult.Success(user)
            }
            is ApiResult.Failure -> result
        }
}

/** SE14: `is_admin` przenoszone 1:1. */
private fun UserMe.toUser() = User(id = id.toString(), email = email, displayName = displayName, isAdmin = isAdmin)
