package app.watify.ui.testing

import app.watify.core.ApiResult
import app.watify.data.ratings.RatingStats
import app.watify.data.ratings.RatingsRepository
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.data.social.Comment
import app.watify.data.social.CommentPage
import app.watify.data.social.CommentsRepository
import app.watify.data.social.LikeState
import app.watify.data.social.LikesRepository

/** Fałszywe repozytoria społeczności (etap 4) — wzorzec jak [FakeRecordingsRepository]. */
class FakeRatingsRepository(private val log: EventLog = EventLog()) : RatingsRepository {
    val rateCalls = mutableListOf<Pair<String, Double>>()
    val topCalls = mutableListOf<Pair<Int, Int>>()

    val rateResponses = Responses<ApiResult<RatingStats>>()
    val topResponses = Responses<ApiResult<RecordingPage>>()

    override suspend fun rate(recordingId: String, value: Double): ApiResult<RatingStats> {
        rateCalls += recordingId to value
        log.events += "rate($recordingId,$value)"
        return rateResponses.next()
    }

    override suspend fun top(limit: Int, offset: Int): ApiResult<RecordingPage> {
        topCalls += limit to offset
        log.events += "top($limit,$offset)"
        return topResponses.next()
    }
}

class FakeLikesRepository(private val log: EventLog = EventLog()) : LikesRepository {
    val likeCalls = mutableListOf<String>()
    val unlikeCalls = mutableListOf<String>()
    /** Wszystkie wywołania w kolejności: `like(id)` / `unlike(id)`. */
    val calls = mutableListOf<String>()

    val likeResponses = Responses<ApiResult<LikeState>>()
    val unlikeResponses = Responses<ApiResult<LikeState>>()

    override suspend fun like(recordingId: String): ApiResult<LikeState> {
        likeCalls += recordingId
        calls += "like($recordingId)"
        log.events += "like($recordingId)"
        return likeResponses.next()
    }

    override suspend fun unlike(recordingId: String): ApiResult<LikeState> {
        unlikeCalls += recordingId
        calls += "unlike($recordingId)"
        log.events += "unlike($recordingId)"
        return unlikeResponses.next()
    }
}

class FakeCommentsRepository(private val log: EventLog = EventLog()) : CommentsRepository {
    val listCalls = mutableListOf<Triple<String, Int, Int>>()
    val addCalls = mutableListOf<Pair<String, String>>()
    val deleteCalls = mutableListOf<String>()

    val listResponses = Responses<ApiResult<CommentPage>>()
    val addResponses = Responses<ApiResult<Comment>>()
    val deleteResponses = Responses<ApiResult<Unit>>()

    override suspend fun list(recordingId: String, limit: Int, offset: Int): ApiResult<CommentPage> {
        listCalls += Triple(recordingId, limit, offset)
        log.events += "list($recordingId,$limit,$offset)"
        return listResponses.next()
    }

    override suspend fun add(recordingId: String, content: String): ApiResult<Comment> {
        addCalls += recordingId to content
        log.events += "add($recordingId,$content)"
        return addResponses.next()
    }

    override suspend fun delete(commentId: String): ApiResult<Unit> {
        deleteCalls += commentId
        log.events += "delete($commentId)"
        return deleteResponses.next()
    }
}

/** Nagranie z polami społeczności. */
fun socialRec(
    id: String = "rec-1",
    ratingAverage: Double? = null,
    ratingCount: Int = 0,
    myRating: Double? = null,
    likeCount: Int = 0,
    likedByMe: Boolean? = null,
): Recording = rec(id).copy(
    ratingAverage = ratingAverage,
    ratingCount = ratingCount,
    myRating = myRating,
    likeCount = likeCount,
    likedByMe = likedByMe,
)

fun comment(
    id: String,
    authorId: String = "u2",
    content: String = "Treść $id",
    recordingId: String = "rec-1",
) = Comment(
    id = id,
    recordingId = recordingId,
    authorId = authorId,
    authorName = "Autor $authorId",
    content = content,
    createdAtMillis = 0,
)

fun comments(from: Int, count: Int, authorId: String = "u2"): List<Comment> =
    (from until from + count).map { comment("c$it", authorId) }
