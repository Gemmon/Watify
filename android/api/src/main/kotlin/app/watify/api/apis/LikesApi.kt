package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPError
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.LikeOut

interface LikesApi {
    /**
     * PUT recordings/{recording_id}/like
     * Like Recording
     * Polubienie nagrania. Idempotentne — ponowne polubienie niczego nie zmienia.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Not authenticated
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @return [LikeOut]
     */
    @PUT("recordings/{recording_id}/like")
    suspend fun likeRecordingRecordingsRecordingIdLikePut(@Path("recording_id") recordingId: java.util.UUID): Response<LikeOut>

    /**
     * DELETE recordings/{recording_id}/like
     * Unlike Recording
     * Cofnięcie polubienia. Idempotentne — także gdy nagranie nie było polubione.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Not authenticated
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @return [LikeOut]
     */
    @DELETE("recordings/{recording_id}/like")
    suspend fun unlikeRecordingRecordingsRecordingIdLikeDelete(@Path("recording_id") recordingId: java.util.UUID): Response<LikeOut>

}
