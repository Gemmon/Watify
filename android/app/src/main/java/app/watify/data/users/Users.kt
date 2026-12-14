package app.watify.data.users

import app.watify.core.ApiResult
import app.watify.data.recordings.RecordingPage

/** Profil twórcy (`GET /users/{id}`) — bez e-maila. */
data class UserProfile(
    val id: String,
    val displayName: String,
    val createdAtMillis: Long,
    /** Liczba nagrań publicznych (także gdy pyta właściciel). */
    val recordingCount: Int,
)

interface UsersRepository {
    /** GET /users/{id}. */
    suspend fun profile(userId: String): ApiResult<UserProfile>

    /** GET /users/{id}/recordings — właściciel ze swoim tokenem dostaje też `unlisted`. */
    suspend fun recordings(userId: String, limit: Int, offset: Int): ApiResult<RecordingPage>
}
