package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPError
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.RankingPage
import app.watify.api.models.RatingIn
import app.watify.api.models.RatingOut

interface RatingsApi {
    /**
     * GET recordings/top
     * List Top Recordings
     * Ranking najwyżej ocenianych nagrań (średnia bayesowska). Nagrania bez ocen są pominięte.  Z tokenem także &#x60;my_rating&#x60; i &#x60;liked_by_me&#x60; zalogowanego.
     * Responses:
     *  - 200: Successful Response
     *  - 422: Validation Error
     *
     * @param limit  (optional, default to 20)
     * @param offset  (optional, default to 0)
     * @return [RankingPage]
     */
    @GET("recordings/top")
    suspend fun listTopRecordingsRecordingsTopGet(@Query("limit") limit: kotlin.Int? = 20, @Query("offset") offset: kotlin.Int? = 0): Response<RankingPage>

    /**
     * PUT recordings/{recording_id}/rating
     * Rate Recording
     * Ocenia nagranie (0,5–5, krok 0,5). Ponowna ocena nadpisuje poprzednią.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Not authenticated
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @param ratingIn 
     * @return [RatingOut]
     */
    @PUT("recordings/{recording_id}/rating")
    suspend fun rateRecordingRecordingsRecordingIdRatingPut(@Path("recording_id") recordingId: java.util.UUID, @Body ratingIn: RatingIn): Response<RatingOut>

}
