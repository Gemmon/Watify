package app.watify.data.recordings

import app.watify.api.models.RankedRecordingOut
import app.watify.api.models.RecordingOut
import app.watify.api.models.RecordingPage as ApiRecordingPage
import app.watify.core.ApiResult

/** Widoczność nagrania (docs/content-spec.md): `public` / `unlisted` (dostęp tylko z linku). */
enum class Visibility { Public, Unlisted }

data class Recording(
    val id: String,
    val title: String,
    /** `owner.display_name`. */
    val authorName: String,
    val durationSeconds: Double,
    val sizeBytes: Long,
    val createdAtMillis: Long,
    // Etap 4 (docs/community-spec.md, „Pola nagrania”).
    /** Zwykła średnia ocen; null ⇔ [ratingCount] == 0. */
    val ratingAverage: Double? = null,
    val ratingCount: Int = 0,
    val likeCount: Int = 0,
    val commentCount: Int = 0,
    /** Ocena oglądającego; null: gość albo zalogowany bez oceny. */
    val myRating: Double? = null,
    /** null: gość. */
    val likedByMe: Boolean? = null,
    // Etap 5 (docs/content-spec.md).
    /** `owner.id`. */
    val ownerId: String = "",
    val visibility: Visibility = Visibility.Public,
)

data class RecordingPage(val items: List<Recording>, val total: Int, val offset: Int)

/** Krótko ważny podpisany link do odtwarzania. */
data class StreamLink(val url: String, val expiresAtMillis: Long)

interface RecordingsRepository {
    suspend fun list(limit: Int, offset: Int): ApiResult<RecordingPage>
    suspend fun get(id: String): ApiResult<Recording>
    suspend fun streamLink(id: String): ApiResult<StreamLink>

    /** GET /recordings?q=&limit=&offset= — [query] wysyłane bez zmian. */
    suspend fun search(query: String, limit: Int, offset: Int): ApiResult<RecordingPage>

    /** PATCH /recordings/{id}; null = pole bez zmiany. */
    suspend fun update(id: String, title: String?, visibility: Visibility?): ApiResult<Recording>

    /** DELETE /recordings/{id}; sukces = 204. */
    suspend fun delete(id: String): ApiResult<Unit>
}

/** RP20: `"public"` / `"unlisted"` 1:1. */
private fun RecordingOut.Visibility.toDomain(): Visibility = when (this) {
    RecordingOut.Visibility.PUBLIC -> Visibility.Public
    RecordingOut.Visibility.UNLISTED -> Visibility.Unlisted
}

private fun RankedRecordingOut.Visibility.toDomain(): Visibility = when (this) {
    RankedRecordingOut.Visibility.PUBLIC -> Visibility.Public
    RankedRecordingOut.Visibility.UNLISTED -> Visibility.Unlisted
}

fun RecordingOut.toDomain(): Recording = Recording(
    id = id.toString(),
    title = title,
    authorName = owner.displayName,
    durationSeconds = durationSeconds,
    sizeBytes = sizeBytes.toLong(),
    createdAtMillis = createdAt.toInstant().toEpochMilli(),
    ratingAverage = ratingAverage,
    ratingCount = ratingCount,
    likeCount = likeCount,
    commentCount = commentCount,
    myRating = myRating,
    likedByMe = likedByMe,
    ownerId = owner.id.toString(),
    visibility = visibility.toDomain(),
)

/** Element rankingu — jak [RecordingOut]; `score` nie jest potrzebny w UI. */
fun RankedRecordingOut.toDomain(): Recording = Recording(
    id = id.toString(),
    title = title,
    authorName = owner.displayName,
    durationSeconds = durationSeconds,
    sizeBytes = sizeBytes.toLong(),
    createdAtMillis = createdAt.toInstant().toEpochMilli(),
    ratingAverage = ratingAverage,
    ratingCount = ratingCount,
    likeCount = likeCount,
    commentCount = commentCount,
    myRating = myRating,
    likedByMe = likedByMe,
    ownerId = owner.id.toString(),
    visibility = visibility.toDomain(),
)

/** Strona nagrań z API (lista, wyszukiwanie, nagrania użytkownika) — RP2, RP21, RP28. */
fun ApiRecordingPage.toDomain(): RecordingPage =
    RecordingPage(items = items.map { it.toDomain() }, total = total, offset = offset)
