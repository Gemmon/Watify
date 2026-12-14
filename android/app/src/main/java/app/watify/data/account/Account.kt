package app.watify.data.account

import app.watify.core.ApiResult
import kotlinx.coroutines.flow.StateFlow

data class User(
    val id: String,
    val email: String,
    val displayName: String,
    /** `UserMe.is_admin` (etap 5) — odczytywane przy restore() i logowaniu/rejestracji. */
    val isAdmin: Boolean = false,
)

sealed interface SessionState {
    /** Przy starcie, przed zakończeniem [AccountRepository.restore]. */
    data object Loading : SessionState
    data object Guest : SessionState
    data class LoggedIn(val user: User) : SessionState
}

interface AccountRepository {
    val session: StateFlow<SessionState>

    /** Odtwarza sesję z zapisanego tokenu (wołane raz przy starcie aplikacji). */
    suspend fun restore()

    suspend fun login(email: String, password: String): ApiResult<User>

    suspend fun register(email: String, password: String, displayName: String): ApiResult<User>

    /** Nigdy nie zawodzi: po powrocie sesja lokalna jest zawsze wyczyszczona. */
    suspend fun logout()
}
