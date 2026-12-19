package app.watify.data.account

import app.watify.core.ApiResult
import app.watify.core.session.User
import kotlinx.coroutines.flow.StateFlow

sealed interface SessionState {
    /** At start, until [AccountRepository.restore] has read the stored session. */
    data object Loading : SessionState
    data object Guest : SessionState
    data class LoggedIn(val user: User) : SessionState
}

/** Sign-in and the session: rules S in docs/mobile/android-contract.md. */
interface AccountRepository {
    val session: StateFlow<SessionState>

    /** Brings back the stored session, then updates the user from `GET /me`. Called once at start. */
    suspend fun restore()

    suspend fun login(email: String, password: String): ApiResult<User>

    /**
     * Credential Manager's server client id when this server offers Google sign-in
     * (`GET /auth/google`), null when it does not (S16).
     */
    suspend fun googleServerClientId(): ApiResult<String?>

    /** Signs in with a Google ID token from Credential Manager (`POST /auth/google/token`, S16). */
    suspend fun loginWithGoogle(idToken: String): ApiResult<User>

    /** The version a new account has to accept (`GET /auth/terms`). */
    suspend fun currentTermsVersion(): ApiResult<String>

    /** Success means the email is on its way; it does not sign in (S12). */
    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        termsVersion: String,
    ): ApiResult<Unit>

    suspend fun forgotPassword(email: String): ApiResult<Unit>

    /** Accepts [version] for the signed-in user (`POST /me/terms`). */
    suspend fun acceptTerms(version: String): ApiResult<Unit>

    /** Reads `GET /me` again, after a change of the profile. */
    suspend fun refreshUser(): ApiResult<User>

    /** Never fails: the local session is always cleared when it returns (S11). */
    suspend fun logout()
}
