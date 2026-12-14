package app.watify.data.users

import app.watify.api.apis.UsersApi
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import app.watify.data.recordings.RecordingPage
import app.watify.data.recordings.toDomain
import java.util.UUID

/** RP27–RP30 w docs/mobile-spec.md. */
class DefaultUsersRepository(private val api: UsersApi) : UsersRepository {
    override suspend fun profile(userId: String): ApiResult<UserProfile> {
        val uuid = parseUuid(userId) ?: return NOT_FOUND
        return apiCall { api.getUserProfileUsersUserIdGet(uuid) }.map {
            UserProfile(
                id = it.id.toString(),
                displayName = it.displayName,
                createdAtMillis = it.createdAt.toInstant().toEpochMilli(),
                recordingCount = it.recordingCount,
            )
        }
    }

    override suspend fun recordings(userId: String, limit: Int, offset: Int): ApiResult<RecordingPage> {
        val uuid = parseUuid(userId) ?: return NOT_FOUND
        return apiCall {
            api.listUserRecordingsUsersUserIdRecordingsGet(uuid, limit = limit, offset = offset)
        }.map { it.toDomain() }
    }

    private companion object {
        // Nie-UUID: backend odpowiedziałby 422 — dla użytkownika to brak profilu (RP30).
        val NOT_FOUND = ApiResult.Failure(ApiFailure.Http(404, null))

        // Ten sam ścisły wzorzec co w pozostałych repozytoriach (UUID.fromString jest zbyt pobłażliwe).
        val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun parseUuid(id: String): UUID? = if (UUID_REGEX.matches(id)) UUID.fromString(id) else null
    }
}
