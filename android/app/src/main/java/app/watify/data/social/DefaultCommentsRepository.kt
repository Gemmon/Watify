package app.watify.data.social

import androidx.compose.foundation.lazy.items
import app.watify.api.apis.CommentsApi
import app.watify.api.models.Comment as ApiComment
import app.watify.api.models.CommentEdit
import app.watify.api.models.CommentThread
import app.watify.api.models.NewComment
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import app.watify.data.NOT_FOUND
import app.watify.data.Page
import app.watify.data.parseUuid
import app.watify.data.withUuid

class DefaultCommentsRepository(private val api: CommentsApi) : CommentsRepository {
    override suspend fun list(trackId: String, limit: Int, cursor: String?): ApiResult<Page<Comment>> =
        withUuid(trackId) { uuid ->
            apiCall { api.listComments(uuid, cursor = cursor, limit = limit) }
                .map { page -> Page(page.items.map { it.toDomain() }, page.nextCursor) }
        }

    override suspend fun add(trackId: String, content: String, parentId: String?): ApiResult<Comment> =
        withUuid(trackId) { uuid ->
            val parent = parentId?.let { parseUuid(it) ?: return NOT_FOUND }
            apiCall { api.createComment(uuid, NewComment(body = content, parentId = parent)) }.map { it.toDomain() }
        }

    override suspend fun edit(commentId: String, content: String): ApiResult<Comment> = withUuid(commentId) { uuid ->
        apiCall { api.editComment(uuid, CommentEdit(body = content)) }.map { it.toDomain() }
    }

    override suspend fun delete(commentId: String): ApiResult<Unit> =
        withUuid(commentId) { uuid -> apiCall { api.deleteComment(uuid) } }
}

private fun ApiComment.toDomain() = Comment(
    id = id.toString(),
    trackId = trackId.toString(),
    authorId = authorId.toString(),
    authorName = authorDisplayName,
    content = body,
    createdAtMillis = createdAt.toInstant().toEpochMilli(),
    isEdited = editedAt != null,
    isRemoved = removed,
    parentId = parentId?.toString(),
)

private fun CommentThread.toDomain() = Comment(
    id = id.toString(),
    trackId = trackId.toString(),
    authorId = authorId.toString(),
    authorName = authorDisplayName,
    content = body,
    createdAtMillis = createdAt.toInstant().toEpochMilli(),
    isEdited = editedAt != null,
    isRemoved = removed,
    replies = replies.map { it.toDomain() },
)
