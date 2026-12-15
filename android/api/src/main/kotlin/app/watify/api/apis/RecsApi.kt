package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPValidationError
import app.watify.api.models.OnboardingGenres
import app.watify.api.models.Problem
import app.watify.api.models.RecommendationShelf
import app.watify.api.models.RecommendationShelfName
import app.watify.api.models.SimilarTracks

interface RecsApi {
    /**
     * GET me/onboarding-genres
     * The caller&#39;s onboarding genres
     * Empty until the caller picks them.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *
     * @return [OnboardingGenres]
     */
    @GET("me/onboarding-genres")
    suspend fun getOnboardingGenres(): Response<OnboardingGenres>

    /**
     * GET me/recommendations
     * A recommendation shelf for the caller
     * &#x60;for_you&#x60;: tracks near the caller&#39;s taste (likes, completed and skipped listens, recent ones weighing more), new uploads of followed users and popular tracks in the onboarding genres, blended and diversified. &#x60;because_you_listened&#x60;: tracks like the caller&#39;s most recently completed track (&#x60;because&#x60;). &#x60;popular_in_genres&#x60;: most played in the onboarding genres (overall without any). Never the caller&#39;s own tracks, tracks played in the last 14 days or liked, or tracks of blocked users. The answer is logged as impressions.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param shelf  (optional)
     * @param limit  (optional, default to 20)
     * @return [RecommendationShelf]
     */
    @GET("me/recommendations")
    suspend fun getRecommendations(@Query("shelf") shelf: RecommendationShelfName? = null, @Query("limit") limit: kotlin.Int? = 20): Response<RecommendationShelf>

    /**
     * GET tracks/{track_id}/similar
     * Tracks that sound like this one
     * Nearest neighbours of the track&#39;s audio embedding (active analyzer version), re-ranked for variety (MMR), with at most 2 tracks per uploader. Only published public tracks the caller may see, never the caller&#39;s own. 404 for a track the caller may not see. For a signed-in caller the answer is logged as impressions of the &#x60;more_like_this&#x60; shelf.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param trackId 
     * @param limit  (optional, default to 10)
     * @return [SimilarTracks]
     */
    @GET("tracks/{track_id}/similar")
    suspend fun listSimilarTracks(@Path("track_id") trackId: java.util.UUID, @Query("limit") limit: kotlin.Int? = 10): Response<SimilarTracks>

    /**
     * PUT me/onboarding-genres
     * Pick the genres For you starts from
     * Replaces the caller&#39;s genres; at least 3 different top-level genres, else 422. Until the caller has listened to or liked anything, For you is popular tracks in these genres (and new uploads of followed users).
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 422: Unprocessable Content
     *
     * @param onboardingGenres 
     * @return [OnboardingGenres]
     */
    @PUT("me/onboarding-genres")
    suspend fun setOnboardingGenres(@Body onboardingGenres: OnboardingGenres): Response<OnboardingGenres>

}
