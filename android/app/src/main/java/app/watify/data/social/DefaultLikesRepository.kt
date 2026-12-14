package app.watify.data.social

import app.watify.api.apis.LikesApi
import app.watify.api.models.LikeOut
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import java.util.UUID

/** RP15, RP19 w docs/mobile-spec.md. */
class DefaultLikesRepository(private val api: LikesApi) : LikesRepository {
    override suspend fun like(recordingId: String): ApiResult<LikeState> {
        val uuid = parseUuid(recordingId) ?: return NOT_FOUND
        return apiCall { api.likeRecordingRecordingsRecordingIdLikePut(uuid) }.map { it.toDomain() }
    }

    override suspend fun unlike(recordingId: String): ApiResult<LikeState> {
        val uuid = parseUuid(recordingId) ?: return NOT_FOUND
        return apiCall { api.unlikeRecordingRecordingsRecordingIdLikeDelete(uuid) }.map { it.toDomain() }
    }

    private fun LikeOut.toDomain() = LikeState(likedByMe = likedByMe, likeCount = likeCount)

    private companion object {
        // Nie-UUID backend odrzuciłby kodem 422 — dla użytkownika to brak nagrania (RP19, jak RP3).
        val NOT_FOUND = ApiResult.Failure(ApiFailure.Http(404, null))

        // Ścisły wzorzec jak w DefaultRecordingsRepository (UUID.fromString jest zbyt pobłażliwe).
        val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun parseUuid(id: String): UUID? = if (UUID_REGEX.matches(id)) UUID.fromString(id) else null
    }
}
