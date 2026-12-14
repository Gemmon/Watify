package app.watify.data.ratings

import app.watify.api.apis.RatingsApi
import app.watify.api.models.RatingIn
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import app.watify.data.recordings.RecordingPage
import app.watify.data.recordings.toDomain
import java.util.UUID

/** RP11–RP14, RP19 w docs/mobile-spec.md. */
class DefaultRatingsRepository(private val api: RatingsApi) : RatingsRepository {
    override suspend fun rate(recordingId: String, value: Double): ApiResult<RatingStats> {
        val uuid = parseUuid(recordingId) ?: return NOT_FOUND
        // RatingIn.value to Double — w JSON idzie jako liczba, nie napis (RP11–RP12).
        return apiCall { api.rateRecordingRecordingsRecordingIdRatingPut(uuid, RatingIn(value)) }.map {
            RatingStats(myRating = it.myRating, ratingAverage = it.ratingAverage, ratingCount = it.ratingCount)
        }
    }

    override suspend fun top(limit: Int, offset: Int): ApiResult<RecordingPage> =
        apiCall { api.listTopRecordingsRecordingsTopGet(limit = limit, offset = offset) }.map { page ->
            RecordingPage(items = page.items.map { it.toDomain() }, total = page.total, offset = page.offset)
        }

    private companion object {
        // Jak w DefaultRecordingsRepository (RP3): nie-UUID to dla użytkownika brak nagrania.
        val NOT_FOUND = ApiResult.Failure(ApiFailure.Http(404, null))

        // UUID.fromString jest zbyt pobłażliwe (przyjmuje np. "1-1-1-1-1"), stąd ścisły wzorzec.
        val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun parseUuid(id: String): UUID? = if (UUID_REGEX.matches(id)) UUID.fromString(id) else null
    }
}
