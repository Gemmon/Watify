package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPValidationError
import app.watify.api.models.OverridesRequest
import app.watify.api.models.PageTrack
import app.watify.api.models.Problem
import app.watify.api.models.Track
import app.watify.api.models.TrackStatus
import app.watify.api.models.TrackStream
import app.watify.api.models.UploadQuota

interface TracksApi {
    /**
     * DELETE tracks/{track_id}/overrides
     * Remove every correction of a track
     * Owner only (404 for anyone else). The analysis is shown again. Idempotent.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [Unit]
     */
    @DELETE("tracks/{track_id}/overrides")
    suspend fun deleteTrackOverrides(@Path("track_id") trackId: java.util.UUID): Response<Unit>

    /**
     * GET tracks/{track_id}
     * A track with its status, analysis and media URLs
     * Anyone may read a published public track; the owner sees it in every state. Others get 404 for a track they may not see.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [Track]
     */
    @GET("tracks/{track_id}")
    suspend fun getTrack(@Path("track_id") trackId: java.util.UUID): Response<Track>

    /**
     * GET tracks/{track_id}/stream
     * A presigned URL to play the track
     * Returns JSON, not a redirect: a media element cannot send the bearer token, so the client fetches this with it and plays &#x60;url&#x60; directly from storage (D-018). Visibility as for &#x60;GET /tracks/{id}&#x60;: others get 404 for a track they may not see. The owner gets 409 &#x60;stream-not-ready&#x60; before processing has made a stream.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [TrackStream]
     */
    @GET("tracks/{track_id}/stream")
    suspend fun getTrackStream(@Path("track_id") trackId: java.util.UUID): Response<TrackStream>

    /**
     * GET me/upload-quota
     * Your remaining uploads in the rolling 24-hour window
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *
     * @return [UploadQuota]
     */
    @GET("me/upload-quota")
    suspend fun getUploadQuota(): Response<UploadQuota>

    /**
     * GET me/tracks
     * List your uploads, newest first
     * Includes the caller&#39;s public and private tracks in every retained state, including unpublished and removed tracks. Optionally filter by status.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Unprocessable Content
     *
     * @param status Filter by track status (optional)
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageTrack]
     */
    @GET("me/tracks")
    suspend fun listMyTracks(@Query("status") status: TrackStatus? = null, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageTrack>

    /**
     * POST tracks/{track_id}/publish
     * Publish a ready track
     * &#x60;ready&#x60; → &#x60;published&#x60;. Publishing a published track again changes nothing; any other state answers 409.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [Track]
     */
    @POST("tracks/{track_id}/publish")
    suspend fun publishTrack(@Path("track_id") trackId: java.util.UUID): Response<Track>

    /**
     * PUT tracks/{track_id}/overrides
     * Correct a track&#39;s genre, style or BPM
     * Owner only (404 for anyone else). The correction is shown, searched and browsed instead of the analysis, which stays stored as it was. Send the fields to change (&#x60;null&#x60; clears one); &#x60;bpm_action&#x60; &#x60;double&#x60; or &#x60;half&#x60; starts from the effective BPM and answers 422 while there is none. &#x60;genre&#x60; must be one of the 15 top-level genres. &#x60;no_style: true&#x60; says the track has no style, so neither a corrected nor the analysed style is shown or matched (422 with a &#x60;style&#x60; string); sending &#x60;style&#x60; or &#x60;no_style: false&#x60; takes it back. Returns the track.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Unprocessable Content
     *
     * @param trackId 
     * @param overridesRequest 
     * @return [Track]
     */
    @PUT("tracks/{track_id}/overrides")
    suspend fun putTrackOverrides(@Path("track_id") trackId: java.util.UUID, @Body overridesRequest: OverridesRequest): Response<Track>

}
