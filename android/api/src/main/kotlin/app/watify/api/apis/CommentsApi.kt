package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.Comment
import app.watify.api.models.CommentEdit
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.NewComment
import app.watify.api.models.PageCommentThread
import app.watify.api.models.Problem

interface CommentsApi {
    /**
     * POST tracks/{track_id}/comments
     * Comment on a track, or reply to a comment
     * Needs the current terms accepted. 404 for a track or parent the caller may not see; 422 for a reply to a reply, a parent on another track, or a word the filter refuses; 429 with &#x60;Retry-After&#x60; past the rate limit.
     * Responses:
     *  - 201: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param trackId 
     * @param newComment 
     * @return [Comment]
     */
    @POST("tracks/{track_id}/comments")
    suspend fun createComment(@Path("track_id") trackId: java.util.UUID, @Body newComment: NewComment): Response<Comment>

    /**
     * DELETE comments/{comment_id}
     * Delete a comment (its replies are hidden with it)
     * For its author and for the owner of the track it sits on. A soft delete: the comment and its replies disappear from every read, moderators still see it in the queue, and open reports on it stay open. Deleting again answers 204. 404 if the caller cannot see it, 403 for anyone else.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param commentId 
     * @return [Unit]
     */
    @DELETE("comments/{comment_id}")
    suspend fun deleteComment(@Path("comment_id") commentId: java.util.UUID): Response<Unit>

    /**
     * PATCH comments/{comment_id}
     * Edit your own comment
     * Needs the current terms accepted and shares the posting rate limit. 403 for someone else&#39;s comment, 409 once a moderator removed it, 422 for a filtered word.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param commentId 
     * @param commentEdit 
     * @return [Comment]
     */
    @PATCH("comments/{comment_id}")
    suspend fun editComment(@Path("comment_id") commentId: java.util.UUID, @Body commentEdit: CommentEdit): Response<Comment>

    /**
     * GET tracks/{track_id}/comments
     * Comments on a track, oldest first, with their replies
     * First-level comments in keyset pages, each with its visible replies. 404 for a track the caller may not see. Signed-out callers allowed.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param trackId 
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageCommentThread]
     */
    @GET("tracks/{track_id}/comments")
    suspend fun listComments(@Path("track_id") trackId: java.util.UUID, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageCommentThread>

}
