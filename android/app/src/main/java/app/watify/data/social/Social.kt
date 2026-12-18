package app.watify.data.social

import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.Track
import kotlinx.coroutines.flow.StateFlow

data class Comment(
    val id: String,
    val trackId: String,
    val authorId: String,
    val authorName: String,
    val content: String,
    val createdAtMillis: Long,
    val isEdited: Boolean = false,
    /** A moderator removed it; the API sends such a comment to its author only (C8). */
    val isRemoved: Boolean = false,
    /** The first-level comment this one answers; null on the first level. */
    val parentId: String? = null,
    /** Oldest first; always empty on a reply (C1). */
    val replies: List<Comment> = emptyList(),
)

interface LikesRepository {
    /** Ids of the tracks the signed-in user likes; null while unknown and for guests (T2). */
    val likedIds: StateFlow<Set<String>?>

    /** Reads the liked ids once per session; calling it again after success does nothing. */
    suspend fun ensureLoaded(): ApiResult<Unit>

    /** Likes or unlikes, and keeps [likedIds] in step: at once, and back again on failure (T3). */
    suspend fun setLiked(trackId: String, liked: Boolean): ApiResult<Unit>

    /** `GET /me/likes`, newest like first. */
    suspend fun list(limit: Int = 20, cursor: String? = null): ApiResult<Page<Track>>
}

interface CommentsRepository {
    suspend fun list(trackId: String, limit: Int = 20, cursor: String? = null): ApiResult<Page<Comment>>

    /** [parentId] is a first-level comment, or null for a new thread. */
    suspend fun add(trackId: String, content: String, parentId: String? = null): ApiResult<Comment>
    suspend fun edit(commentId: String, content: String): ApiResult<Comment>
    suspend fun delete(commentId: String): ApiResult<Unit>
}
