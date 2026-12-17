package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPValidationError
import app.watify.api.models.ListenBatch
import app.watify.api.models.ListenBatchResult
import app.watify.api.models.PageHistoryEntry
import app.watify.api.models.PageLikedTrack
import app.watify.api.models.Problem

interface EngagementApi {
    /**
     * PUT tracks/{track_id}/like
     * Like a track
     * Idempotent: liking a liked track changes nothing. 404 for a track the caller may not see.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [Unit]
     */
    @PUT("tracks/{track_id}/like")
    suspend fun likeTrack(@Path("track_id") trackId: java.util.UUID): Response<Unit>

    /**
     * GET me/history
     * The caller&#39;s listening history, newest first
     * One entry per listen the caller started; starts of the same track in a row are one entry, at the latest. Covers the last 180 days, after which raw listen events are rolled up. Private to the caller. Tracks the caller may no longer see are left out.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageHistoryEntry]
     */
    @GET("me/history")
    suspend fun listMyHistory(@Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageHistoryEntry>

    /**
     * GET me/likes
     * The caller&#39;s liked tracks, newest like first
     * Tracks the caller may no longer see (unpublished, made private by another owner) are left out.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageLikedTrack]
     */
    @GET("me/likes")
    suspend fun listMyLikes(@Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageLikedTrack>

    /**
     * POST listens
     * Record a batch of listen events
     * Up to 100 &#x60;start&#x60; and &#x60;end&#x60; events, no periodic progress events. Safe to resend: events are keyed by &#x60;client_event_id&#x60; per user, so a resent batch is not counted twice. A &#x60;start&#x60; with no &#x60;end&#x60; after 24 hours is closed by the nightly job. A batch with a completed or skipped listen queues a refresh of the caller&#39;s taste (For you).
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 422: Unprocessable Content
     *
     * @param listenBatch 
     * @return [ListenBatchResult]
     */
    @POST("listens")
    suspend fun recordListens(@Body listenBatch: ListenBatch): Response<ListenBatchResult>

    /**
     * DELETE tracks/{track_id}/like
     * Remove a like
     * Idempotent: 204 whether or not the track was liked.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [Unit]
     */
    @DELETE("tracks/{track_id}/like")
    suspend fun unlikeTrack(@Path("track_id") trackId: java.util.UUID): Response<Unit>

}
