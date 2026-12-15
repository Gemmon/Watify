package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.NewTrack
import app.watify.api.models.Problem
import app.watify.api.models.Track
import app.watify.api.models.TrackDraft

interface UploadsApi {
    /**
     * POST tracks/{track_id}/complete
     * Finish an upload: check the file and start processing
     * Checks the uploaded original (at most 200 MB, an audio file), moves the track to &#x60;uploaded&#x60; and queues processing. A file over the limit or not audio is deleted and the track &#x60;rejected&#x60; (422). 409 while the file has not arrived, 410 once the upload URL expired without it. Calling it again after success answers the track as it is.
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

}
