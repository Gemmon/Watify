package app.watify.core.session

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** The access and refresh token of one sign-in. The refresh token works once (D-022). */
@Serializable
data class Tokens(val access: String, val refresh: String) {
    /** Tokens never reach a log by accident. */
    override fun toString(): String = "Tokens(…)"
}

/** The signed-in user as last read from `GET /me`. */
@Serializable
data class User(
    val id: String,
    val email: String,
    val displayName: String,
    val isAdmin: Boolean = false,
    val termsAccepted: Boolean = true,
    val locale: String? = null,
    /** A presigned link, so it can be out of date; see [app.watify.ui.common.UserAvatar]. */
    val avatarUrl: String? = null,
)

/** [user] is null between storing a new pair and the first `GET /me` (S10). */
@Serializable
data class StoredSession(val tokens: Tokens, val user: User? = null)

/** Durable store of the session: S2, S5 and S8 in docs/mobile/android-contract.md. */
interface SessionStore {
    /** What is in memory now; null means no session. Always null before [load]. */
    val session: StateFlow<StoredSession?>

    /** Reads the stored session into [session] and returns it. */
    suspend fun load(): StoredSession?

    suspend fun save(session: StoredSession)

    /** Swaps the pair only while [oldRefresh] is still the stored one; the user stays. */
    suspend fun replaceTokens(oldRefresh: String, tokens: Tokens): Boolean

    /** Stores the user only while that same user (or nobody yet) is signed in. */
    suspend fun updateUser(user: User)

    suspend fun clear()

    /** Clears the session only while [refresh] is still the stored refresh token. */
    suspend fun clearIfCurrent(refresh: String): Boolean
}

/** Encrypts the session before it is written. */
interface TokenCipher {
    fun encrypt(plain: String): String

    /** null when it cannot be decrypted (for example the key is gone). */
    fun decrypt(encoded: String): String?
}
