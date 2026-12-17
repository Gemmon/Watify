package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.CoverRequest
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.MultipartDraft
import app.watify.api.models.NewMultipartTrack
import app.watify.api.models.NewTrack
import app.watify.api.models.Problem
import app.watify.api.models.RenewedUpload
import app.watify.api.models.Track
import app.watify.api.models.TrackChanges
import app.watify.api.models.TrackDraft
import app.watify.api.models.UploadParts
import app.watify.api.models.UploadRenewal
import app.watify.api.models.UploadTarget

interface UploadsApi {
    /**
     * POST tracks/{track_id}/cover/complete
     * Use the uploaded cover
     * Owner only (404 for anyone else). Checks the image (JPEG, PNG or WebP, at most 10 MB; 422 and deleted otherwise) and resizes it in the background: the track answers &#x60;cover_processing: true&#x60; until the new cover is in &#x60;media&#x60;. 409 while the image has not arrived.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *
     * @param trackId 
     * @return [Track]
     */
    @POST("tracks/{track_id}/cover/complete")
    suspend fun completeTrackCover(@Path("track_id") trackId: java.util.UUID): Response<Track>

    /**
     * POST tracks/{track_id}/complete
     * Finish an upload: check the file and start processing
     * Checks the uploaded original (at most 200 MB, an audio file), moves the track to &#x60;uploaded&#x60; and queues processing. A file over the limit or not audio is deleted and the track &#x60;rejected&#x60; (422). 409 while the file has not arrived or while the draft has &#x60;details_pending&#x60;, 410 once the upload URL expired without the file. Calling it again after success answers the track as it is. Optional: once the file has arrived, the server does the same by itself within a few minutes; this call only makes it sooner.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 410: Gone
     *  - 422: Unprocessable Content
     *
     * @param trackId 
     * @return [Track]
     */
    @POST("tracks/{track_id}/complete")
    suspend fun completeTrackUpload(@Path("track_id") trackId: java.util.UUID): Response<Track>

    /**
     * POST tracks/multipart
     * Start an upload in parts, which can go on after it was cut off
     * Like &#x60;POST /tracks&#x60;, for a file sent in parts: there is no URL for the whole file, and &#x60;POST /tracks/{id}/upload-parts&#x60; gives one for each part.
     * Responses:
     *  - 201: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param newMultipartTrack 
     * @return [MultipartDraft]
     */
    @POST("tracks/multipart")
    suspend fun createMultipartTrack(@Body newMultipartTrack: NewMultipartTrack): Response<MultipartDraft>

    /**
     * POST tracks
     * Start an upload: create a draft track and get presigned PUT URLs
     * 
     * Responses:
     *  - 201: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param newTrack 
     * @return [TrackDraft]
     */
    @POST("tracks")
    suspend fun createTrack(@Body newTrack: NewTrack): Response<TrackDraft>

    /**
     * POST tracks/{track_id}/cover
     * Get an upload URL for a new cover
     * Owner only (404 for anyone else). For a &#x60;ready&#x60;, &#x60;published&#x60; or &#x60;held_for_review&#x60; track (409 otherwise; a draft uses &#x60;renew-upload&#x60;). PUT the image to the URL, then call &#x60;POST /tracks/{id}/cover/complete&#x60;. The audio never changes.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *
     * @param trackId 
     * @param coverRequest 
     * @return [UploadTarget]
     */
    @POST("tracks/{track_id}/cover")
    suspend fun createTrackCoverUpload(@Path("track_id") trackId: java.util.UUID, @Body coverRequest: CoverRequest): Response<UploadTarget>

    /**
     * DELETE tracks/{track_id}/cover
     * Remove the cover
     * Owner only (404 for anyone else). The track shows the generated cover instead. Same states as &#x60;POST /tracks/{id}/cover&#x60;.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [Unit]
     */
    @DELETE("tracks/{track_id}/cover")
    suspend fun deleteTrackCover(@Path("track_id") trackId: java.util.UUID): Response<Unit>

    /**
     * DELETE tracks/{track_id}
     * Delete a track, or discard an upload that has not ended
     * Owner only (404 for anyone else, and when repeated). A &#x60;draft&#x60; is discarded with what was sent for it, for a user who picked another file or none; stop the PUT first. A track whose upload has ended is deleted for good: it leaves search, likes and every playlist, and its files are deleted. With an open report it is hidden at once and kept for moderators until the report is closed or for 90 days (#122). Deleted and discarded tracks from the last 24 hours count towards the daily quota, except five discarded drafts. 409 while the track is &#x60;uploaded&#x60; or &#x60;processing&#x60;, and for a &#x60;removed&#x60; one.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Validation Error
     *
     * @param trackId 
     * @return [Unit]
     */
    @DELETE("tracks/{track_id}")
    suspend fun discardTrackUpload(@Path("track_id") trackId: java.util.UUID): Response<Unit>

    /**
     * POST tracks/{track_id}/renew-upload
     * Get new upload URLs for the same draft
     * For an upload whose URL expired, or that needs a cover URL it did not ask for (for multipart drafts, this endpoint signs only the cover). Renewing does not count towards the quota again. Earlier URLs keep working until they expire. 409 once the upload has ended (&#x60;track_status&#x60; says how), 410 &#x60;upload-draft-expired&#x60; when the draft is older than 24 hours.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 410: Gone
     *  - 422: Unprocessable Content
     *
     * @param trackId 
     * @param uploadRenewal 
     * @return [RenewedUpload]
     */
    @POST("tracks/{track_id}/renew-upload")
    suspend fun renewTrackUpload(@Path("track_id") trackId: java.util.UUID, @Body uploadRenewal: UploadRenewal): Response<RenewedUpload>

    /**
     * POST tracks/{track_id}/upload-parts
     * Which parts of an upload have arrived, and URLs for the others
     * For a draft made with &#x60;POST /tracks/multipart&#x60;: the first call starts the transfer, and the same call continues one that was cut off, also from another page or hours later. PUT each missing part to its URL, then call &#x60;complete&#x60; (the server finishes by itself if the client is gone). Call again for new URLs when these expire. A part that arrived with the wrong size is missing. 404 when the draft is gone, 410 &#x60;upload-draft-expired&#x60; when it is older than 24 hours, 409 &#x60;illegal-transition&#x60; once the upload has ended (&#x60;track_status&#x60; says how), 409 &#x60;upload-not-in-parts&#x60; for a draft made with &#x60;POST /tracks&#x60;.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 410: Gone
     *  - 422: Validation Error
     *  - 429: Too Many Requests
     *
     * @param trackId ID of the multipart draft
     * @return [UploadParts]
     */
    @POST("tracks/{track_id}/upload-parts")
    suspend fun signTrackUploadParts(@Path("track_id") trackId: java.util.UUID): Response<UploadParts>

    /**
     * PATCH tracks/{track_id}
     * Change a track&#39;s title, description, tags or visibility
     * Owner only (404 for anyone else). Send only what changes. Works in every state except &#x60;rejected&#x60; and &#x60;removed&#x60; (409). A private track disappears for others at once; a stream URL someone already has works until it expires.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *
     * @param trackId 
     * @param trackChanges 
     * @return [Track]
     */
    @PATCH("tracks/{track_id}")
    suspend fun updateTrack(@Path("track_id") trackId: java.util.UUID, @Body trackChanges: TrackChanges): Response<Track>

}
