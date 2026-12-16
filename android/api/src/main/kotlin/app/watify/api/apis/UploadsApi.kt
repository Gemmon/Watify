package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPValidationError
import app.watify.api.models.NewTrack
import app.watify.api.models.Problem
import app.watify.api.models.Track
import app.watify.api.models.TrackChanges
import app.watify.api.models.TrackDraft
import app.watify.api.models.UploadRenewal

interface UploadsApi {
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
     * DELETE tracks/{track_id}
     * Discard an upload that has not ended
     * Owner only (404 for anyone else, and when repeated). Deletes a &#x60;draft&#x60; and what was sent for it, for a user who picked another file or none; stop the PUT first. Five discarded uploads in 24 hours do not count towards the daily quota, further ones do. Any other state answers 409.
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
     * For an upload whose URL expired, or that needs a cover URL it did not ask for. The draft stays the same and does not count towards the daily quota again. Earlier URLs keep working until they expire. 409 once the upload has ended (&#x60;track_status&#x60; says how), 410 &#x60;upload-draft-expired&#x60; when the draft is older than 24 hours.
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
     * @return [TrackDraft]
     */
    @POST("tracks/{track_id}/renew-upload")
    suspend fun renewTrackUpload(@Path("track_id") trackId: java.util.UUID, @Body uploadRenewal: UploadRenewal): Response<TrackDraft>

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
