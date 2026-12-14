package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.CommentIn
import app.watify.api.models.CommentOut
import app.watify.api.models.CommentPage
import app.watify.api.models.HTTPError
import app.watify.api.models.HTTPValidationError

interface CommentsApi {
    /**
     * POST recordings/{recording_id}/comments
     * Add Comment
     * Dodaje komentarz zalogowanego użytkownika (1–1000 znaków po obcięciu białych znaków).
     * Responses:
     *  - 201: Successful Response
     *  - 401: Not authenticated
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @param commentIn 
     * @return [CommentOut]
     */
    @POST("recordings/{recording_id}/comments")
    suspend fun addCommentRecordingsRecordingIdCommentsPost(@Path("recording_id") recordingId: java.util.UUID, @Body commentIn: CommentIn): Response<CommentOut>

    /**
     * DELETE comments/{comment_id}
     * Delete Comment
     * Usuwa komentarz — jego autor lub administrator (docs/content-spec.md, A11).
     * Responses:
     *  - 204: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only delete your own comments
     *  - 404: Comment not found
     *  - 422: Validation Error
     *
     * @param commentId 
     * @return [Unit]
     */
    @DELETE("comments/{comment_id}")
    suspend fun deleteCommentCommentsCommentIdDelete(@Path("comment_id") commentId: java.util.UUID): Response<Unit>

    /**
     * GET recordings/{recording_id}/comments
     * List Comments
     * Komentarze nagrania od najnowszych. Dostępne bez logowania.
     * Responses:
     *  - 200: Successful Response
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @param limit  (optional, default to 20)
     * @param offset  (optional, default to 0)
     * @return [CommentPage]
     */
    @GET("recordings/{recording_id}/comments")
    suspend fun listCommentsRecordingsRecordingIdCommentsGet(@Path("recording_id") recordingId: java.util.UUID, @Query("limit") limit: kotlin.Int? = 20, @Query("offset") offset: kotlin.Int? = 0): Response<CommentPage>

}
