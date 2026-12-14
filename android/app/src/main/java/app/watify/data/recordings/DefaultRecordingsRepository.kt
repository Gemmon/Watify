package app.watify.data.recordings

import app.watify.api.apis.RecordingsApi
import app.watify.api.models.RecordingUpdate
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import java.util.UUID

/** RP1–RP4, RP20–RP26, RP30 w docs/mobile-spec.md. */
class DefaultRecordingsRepository(private val api: RecordingsApi) : RecordingsRepository {
    override suspend fun list(limit: Int, offset: Int): ApiResult<RecordingPage> =
        apiCall { api.listRecordingsRecordingsGet(limit = limit, offset = offset) }.map { it.toDomain() }

    override suspend fun get(id: String): ApiResult<Recording> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        return apiCall { api.getRecordingRecordingsRecordingIdGet(uuid) }.map { it.toDomain() }
    }

    override suspend fun streamLink(id: String): ApiResult<StreamLink> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        return apiCall { api.getStreamUrlRecordingsRecordingIdStreamGet(uuid) }.map {
            StreamLink(url = it.url, expiresAtMillis = it.expiresAt.toInstant().toEpochMilli())
        }
    }

    /** RP21–RP22: fraza bez zmian — kodowanie URL robi Retrofit (`@Query`). */
    override suspend fun search(query: String, limit: Int, offset: Int): ApiResult<RecordingPage> =
        apiCall { api.listRecordingsRecordingsGet(limit = limit, offset = offset, q = query) }.map { it.toDomain() }

    /** RP23–RP25, RP30: null = pole pominięte (bez zmiany po stronie API). */
    override suspend fun update(id: String, title: String?, visibility: Visibility?): ApiResult<Recording> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        val body = RecordingUpdate(title = title, visibility = visibility?.toApi())
        return apiCall { api.updateRecordingRecordingsRecordingIdPatch(uuid, body) }.map { it.toDomain() }
    }

    /** RP26, RP30: 204 → `Success(Unit)`. */
    override suspend fun delete(id: String): ApiResult<Unit> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        return apiCall { api.deleteRecordingRecordingsRecordingIdDelete(uuid) }
    }

    private companion object {
        // Backend odrzuciłby nie-UUID kodem 422 — dla użytkownika to po prostu brak nagrania (RP3).
        val NOT_FOUND = ApiResult.Failure(ApiFailure.Http(404, null))

        // UUID.fromString jest zbyt pobłażliwe (przyjmuje np. "1-1-1-1-1"), stąd ścisły wzorzec.
        val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun parseUuid(id: String): UUID? = if (UUID_REGEX.matches(id)) UUID.fromString(id) else null

        fun Visibility.toApi(): RecordingUpdate.Visibility = when (this) {
            Visibility.Public -> RecordingUpdate.Visibility.PUBLIC
            Visibility.Unlisted -> RecordingUpdate.Visibility.UNLISTED
        }
    }
}
