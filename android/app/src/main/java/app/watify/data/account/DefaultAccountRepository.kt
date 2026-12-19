package app.watify.data.account

import app.watify.api.models.AcceptTermsRequest
import app.watify.api.models.ForgotPasswordRequest
import app.watify.api.models.GoogleTokenRequest
import app.watify.api.models.LoginRequest
import app.watify.api.models.Me
import app.watify.api.models.ProfileChanges
import app.watify.api.models.RefreshRequest
import app.watify.api.models.RegisterRequest
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.TokenRefresher
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.core.session.SessionStore
import app.watify.core.session.StoredSession
import app.watify.core.session.Tokens
import app.watify.core.session.User
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.IOException

class DefaultAccountRepository(
    private val api: WatifyApi,
    private val store: SessionStore,
    private val refresher: TokenRefresher,
    scope: CoroutineScope,
    private val currentLanguage: () -> String = { "en" },
) : AccountRepository {
    private val restored = MutableStateFlow(false)

    /** Follows the store, so a session ended by a refused refresh shows up here at once (S6). */
    override val session: StateFlow<SessionState> =
        combine(restored, store.session) { ready, stored -> stateOf(ready, stored) }
            .stateIn(scope, SharingStarted.Eagerly, SessionState.Loading)

    private fun stateOf(ready: Boolean, stored: StoredSession?): SessionState = when {
        !ready -> SessionState.Loading
        // A pair without a user is a sign-in that has not finished yet (S10).
        stored?.user == null -> SessionState.Guest
        else -> SessionState.LoggedIn(stored.user)
    }

    /** Waits until [session] shows what is stored: the next screen decides by it (M2, U7). */
    private suspend fun awaitSession() {
        session.first { it == stateOf(restored.value, store.session.value) }
    }

    override suspend fun restore() {
        val stored = store.load()
        if (stored != null && stored.user == null) {
            // The app closed between storing the pair and reading the user: finish that now.
            refreshUser()
            restored.value = true
            return
        }
        restored.value = true
        if (stored != null) refreshUser()
    }

    override suspend fun login(email: String, password: String): ApiResult<User> = signIn(
        apiCall { api.auth.login(LoginRequest(email = email, password = password)) }
            .map { it.accessToken to it.refreshToken },
    )

    override suspend fun googleServerClientId(): ApiResult<String?> =
        apiCall { api.auth.googleConfig() }.map { config -> config.serverClientId?.takeIf { config.enabled } }

    override suspend fun loginWithGoogle(idToken: String): ApiResult<User> = signIn(
        apiCall { api.auth.googleToken(GoogleTokenRequest(idToken = idToken)) }
            .map { it.accessToken to it.refreshToken },
    )

    /** Stores the pair, reads the user and only then is signed in; a failure leaves no tokens (S10). */
    private suspend fun signIn(answer: ApiResult<Pair<String, String?>>): ApiResult<User> {
        val tokens = when (answer) {
            is ApiResult.Failure -> return answer
            is ApiResult.Success -> {
                val (access, refresh) = answer.value
                refresh ?: return ApiResult.Failure(ApiFailure.Unexpected("sign-in without a refresh token"))
                Tokens(access = access, refresh = refresh)
            }
        }
        try {
            store.save(StoredSession(tokens))
        } catch (e: IOException) {
            return ApiResult.Failure(ApiFailure.Unexpected(e.message))
        }
        val user = refreshUser()
        if (user is ApiResult.Failure) withContext(NonCancellable) { store.clear() }
        awaitSession()
        return user
    }

    override suspend fun currentTermsVersion(): ApiResult<String> =
        apiCall { api.auth.currentTerms() }.map { it.version }

    override suspend fun register(
        email: String,
        password: String,
        displayName: String,
        termsVersion: String,
    ): ApiResult<Unit> = apiCall {
        val language = currentLanguage()
        api.auth.register(
            RegisterRequest(
                displayName = displayName,
                email = email,
                password = password,
                termsVersion = termsVersion,
                locale = RegisterRequest.Locale.entries.firstOrNull { it.value == language },
            ),
        )
    }.map { }

    override suspend fun forgotPassword(email: String): ApiResult<Unit> =
        apiCall { api.auth.forgotPassword(ForgotPasswordRequest(email = email)) }.map { }

    override suspend fun acceptTerms(version: String): ApiResult<Unit> {
        val result = apiCall { api.legal.acceptTerms(AcceptTermsRequest(termsVersion = version)) }
        if (result is ApiResult.Success) {
            store.session.value?.user?.let { store.updateUser(it.copy(termsAccepted = true)) }
            awaitSession()
        }
        return result
    }

    override suspend fun refreshUser(): ApiResult<User> {
        val result = apiCall { api.users.getMe() }.map { it.toUser() }
        if (result is ApiResult.Success) store.updateUser(result.value)
        return result
    }

    suspend fun updateLocale(userId: String, language: String): ApiResult<Unit> {
        val locale = ProfileChanges.Locale.entries.first { it.value == language }
        val result = apiCall { api.users.updateMe(ProfileChanges(locale = locale)) }
        if (result is ApiResult.Success) {
            store.session.value?.user?.takeIf { it.id == userId }?.let {
                store.updateUser(it.copy(locale = result.value.locale?.value))
            }
            awaitSession()
        }
        return result.map { }
    }

    override suspend fun logout() {
        try {
            // Waits for a running refresh: the server must revoke the pair it knows as current.
            refresher.withoutRefresh {
                store.session.value?.let { current ->
                    apiCall { api.auth.logout(RefreshRequest(refreshToken = current.tokens.refresh)) }
                }
            }
        } finally {
            withContext(NonCancellable) { store.clear() }
        }
        awaitSession()
    }
}

private fun Me.toUser() = User(
    id = id.toString(),
    email = email,
    displayName = displayName,
    isAdmin = role == Me.Role.ADMIN,
    termsAccepted = termsAccepted,
    locale = locale?.value,
    avatarUrl = avatarUrl,
)
