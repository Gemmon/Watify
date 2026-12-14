package app.watify.data.ratings

import app.watify.core.ApiResult
import app.watify.data.recordings.RecordingPage

/** Stan oceny po zapisie (`RatingOut`). */
data class RatingStats(val myRating: Double, val ratingAverage: Double, val ratingCount: Int)

interface RatingsRepository {
    /** PUT /recordings/{id}/rating z `{"value": <liczba JSON>}`. */
    suspend fun rate(recordingId: String, value: Double): ApiResult<RatingStats>

    /** GET /recordings/top — elementy jak `RecordingOut` (pole `score` pomijane). */
    suspend fun top(limit: Int, offset: Int): ApiResult<RecordingPage>
}
