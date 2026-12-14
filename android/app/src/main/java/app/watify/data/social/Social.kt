package app.watify.data.social

import app.watify.core.ApiResult

/** Stan polubienia po operacji (`LikeOut`). */
data class LikeState(val likedByMe: Boolean, val likeCount: Int)

data class Comment(
    val id: String,
    val recordingId: String,
    /** `author.id`. */
    val authorId: String,
    /** `author.display_name`. */
    val authorName: String,
    val content: String,
    val createdAtMillis: Long,
)

data class CommentPage(val items: List<Comment>, val total: Int, val offset: Int)

interface LikesRepository {
    /** PUT /recordings/{id}/like. */
    suspend fun like(recordingId: String): ApiResult<LikeState>

    /** DELETE /recordings/{id}/like. */
    suspend fun unlike(recordingId: String): ApiResult<LikeState>
}

interface CommentsRepository {
    suspend fun list(recordingId: String, limit: Int, offset: Int): ApiResult<CommentPage>

    /** POST /recordings/{id}/comments z `{"content": content}` (treść bez zmian). */
    suspend fun add(recordingId: String, content: String): ApiResult<Comment>

    /** DELETE /comments/{id}; sukces = 204. */
    suspend fun delete(commentId: String): ApiResult<Unit>
}
