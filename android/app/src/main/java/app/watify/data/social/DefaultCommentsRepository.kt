package app.watify.data.social

import app.watify.api.apis.CommentsApi
import app.watify.api.models.CommentIn
import app.watify.api.models.CommentOut
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import java.util.UUID

/** RP16–RP19 w docs/mobile-spec.md. */
class DefaultCommentsRepository(private val api: CommentsApi) : CommentsRepository {
    override suspend fun list(recordingId: String, limit: Int, offset: Int): ApiResult<CommentPage> {
        val uuid = parseUuid(recordingId) ?: return NOT_FOUND
        return apiCall {
            api.listCommentsRecordingsRecordingIdCommentsGet(uuid, limit = limit, offset = offset)
        }.map { page ->
            CommentPage(items = page.items.map { it.toDomain() }, total = page.total, offset = page.offset)
        }
    }

    override suspend fun add(recordingId: String, content: String): ApiResult<Comment> {
        val uuid = parseUuid(recordingId) ?: return NOT_FOUND
        return apiCall { api.addCommentRecordingsRecordingIdCommentsPost(uuid, CommentIn(content = content)) }
            .map { it.toDomain() }
    }

    override suspend fun delete(commentId: String): ApiResult<Unit> {
        val uuid = parseUuid(commentId) ?: return NOT_FOUND
        // Sukces = 204 bez treści; apiCall zwraca wtedy Success(Unit).
        return apiCall { api.deleteCommentCommentsCommentIdDelete(uuid) }
    }

    private fun CommentOut.toDomain() = Comment(
        id = id.toString(),
        recordingId = recordingId.toString(),
        authorId = author.id.toString(),
        authorName = author.displayName,
        content = content,
        createdAtMillis = createdAt.toInstant().toEpochMilli(),
    )

    private companion object {
        // Nie-UUID backend odrzuciłby kodem 422 — dla użytkownika to brak zasobu (RP19, jak RP3).
        val NOT_FOUND = ApiResult.Failure(ApiFailure.Http(404, null))

        // Ścisły wzorzec jak w DefaultRecordingsRepository (UUID.fromString jest zbyt pobłażliwe).
        val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun parseUuid(id: String): UUID? = if (UUID_REGEX.matches(id)) UUID.fromString(id) else null
    }
}
