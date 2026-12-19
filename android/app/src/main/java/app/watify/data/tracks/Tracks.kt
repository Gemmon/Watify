package app.watify.data.tracks

import app.watify.api.models.AnalysisStatus as ApiAnalysisStatus
import app.watify.api.models.Track as ApiTrack
import app.watify.api.models.TrackStatus as ApiTrackStatus
import app.watify.api.models.Visibility as ApiVisibility
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.data.Page
import app.watify.data.upload.Draft
import app.watify.data.users.UserNames
import kotlinx.serialization.Serializable

/** Who can see a track or a playlist; private is the owner's alone. */
@kotlinx.serialization.Serializable
enum class Visibility { Public, Private }

enum class TrackStatus {
    Draft, Uploaded, Processing, Ready, Published, Rejected, Failed, HeldForReview, Removed;

    /** The status does not change by itself any more (U8). */
    val isSettled: Boolean get() = this != Draft && this != Uploaded && this != Processing
}

enum class AnalysisStatus { Pending, Done, Failed }

data class Track(
    val id: String,
    val title: String,
    val ownerId: String = "",
    /** Empty while the name is not known (T1). */
    val authorName: String = "",
    val durationSeconds: Double? = null,
    val createdAtMillis: Long = 0,
    val publishedAtMillis: Long? = null,
    val visibility: Visibility = Visibility.Public,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val status: TrackStatus = TrackStatus.Published,
    /** Why it was rejected or failed; only the owner gets it. */
    val statusReason: String? = null,
    val analysisStatus: AnalysisStatus = AnalysisStatus.Done,
    /** The uploader's correction where there is one, otherwise the analysis. */
    val genre: String? = null,
    val style: String? = null,
    val bpm: Double? = null,
    /** For example "F minor". */
    val key: String? = null,
    val isCorrected: Boolean = false,
    /** Presigned links: they stop working after an hour, so they are never a cache key (T4). */
    val coverSmallUrl: String? = null,
    val coverLargeUrl: String? = null,
    /** Changes with the cover itself, which keeps its links' object keys: the covers' cache key (#122). */
    val coverVersion: String? = null,
    val peaksUrl: String? = null,
    /** A new cover is being resized; the cover links still show the previous one (owner only, #122). */
    val isCoverProcessing: Boolean = false,
    /** Public like count (D-084); zero while nothing is counted. */
    val likes: Int = 0,
    /** Public play count (D-084), recounted once a day. */
    val plays: Int = 0,
) {
    /** It can be played, but its genre and tempo are still being worked out (T6). */
    val isAnalysing: Boolean
        get() = analysisStatus == AnalysisStatus.Pending && isPlayable

    /** Its audio is there: it is published, or only waits for that. */
    val isPlayable: Boolean get() = status == TrackStatus.Ready || status == TrackStatus.Published

    /** The server is still working on it, so it changes by itself. */
    val isInProgress: Boolean
        get() = isAnalysing || status == TrackStatus.Uploaded || status == TrackStatus.Processing
}

/** A short-lived presigned link to the audio. */
data class StreamLink(val url: String, val expiresAtMillis: Long)

enum class TrackSort { New, Popular }

enum class SearchSort { Relevance, New, Popular }

data class TrackFilters(
    val genre: String? = null,
    val style: String? = null,
    val bpmMin: Double? = null,
    val bpmMax: Double? = null,
    /** Search only. */
    val key: String? = null,
)

data class FoundUser(val id: String, val displayName: String)

/** [users] comes with the first page only. */
data class SearchPage(val tracks: Page<Track>, val users: List<FoundUser>)

data class GenreInfo(val name: String, val trackCount: Int, val styles: List<String>)

data class BpmRange(val label: String, val min: Double?, val max: Double?, val trackCount: Int)

/** A new value for one field; [value] null clears the correction, which brings the analysis back. */
data class Change<T>(val value: T?)

/** The uploader's corrections to change; a null field is left as it is (C5). */
data class Corrections(
    val genre: Change<String>? = null,
    val style: Change<String>? = null,
    val bpm: Change<Double>? = null,
) {
    val isEmpty: Boolean get() = genre == null && style == null && bpm == null
}

interface TracksRepository {
    suspend fun list(
        sort: TrackSort,
        filters: TrackFilters = TrackFilters(),
        limit: Int = PAGE_SIZE,
        cursor: String? = null,
    ): ApiResult<Page<Track>>

    suspend fun search(
        query: String?,
        filters: TrackFilters = TrackFilters(),
        sort: SearchSort = SearchSort.Relevance,
        limit: Int = PAGE_SIZE,
        cursor: String? = null,
    ): ApiResult<SearchPage>

    /** The signed-in user's own tracks in every state, newest first (U10). */
    suspend fun mine(limit: Int = PAGE_SIZE, cursor: String? = null): ApiResult<Page<Track>>

    suspend fun get(id: String): ApiResult<Track>
    suspend fun streamLink(id: String): ApiResult<StreamLink>
    suspend fun similar(id: String, limit: Int = 10): ApiResult<List<Track>>
    suspend fun genres(): ApiResult<List<GenreInfo>>
    suspend fun bpmRanges(genre: String? = null): ApiResult<List<BpmRange>>

    suspend fun publish(id: String): ApiResult<Track>
    suspend fun correct(id: String, corrections: Corrections): ApiResult<Track>

    /** Doubles or halves the tempo, for tracks analysed at half or double time. */
    suspend fun scaleBpm(id: String, double: Boolean): ApiResult<Track>
    suspend fun clearCorrections(id: String): ApiResult<Unit>

    companion object {
        const val PAGE_SIZE = 20
    }
}

internal fun ApiVisibility.toDomain(): Visibility = when (this) {
    ApiVisibility.PUBLIC -> Visibility.Public
    ApiVisibility.PRIVATE -> Visibility.Private
}

internal fun Visibility.toApi(): ApiVisibility = when (this) {
    Visibility.Public -> ApiVisibility.PUBLIC
    Visibility.Private -> ApiVisibility.PRIVATE
}

private fun ApiTrackStatus.toDomain(): TrackStatus = when (this) {
    ApiTrackStatus.DRAFT -> TrackStatus.Draft
    ApiTrackStatus.UPLOADED -> TrackStatus.Uploaded
    ApiTrackStatus.PROCESSING -> TrackStatus.Processing
    ApiTrackStatus.READY -> TrackStatus.Ready
    ApiTrackStatus.PUBLISHED -> TrackStatus.Published
    ApiTrackStatus.REJECTED -> TrackStatus.Rejected
    ApiTrackStatus.FAILED -> TrackStatus.Failed
    ApiTrackStatus.HELD_FOR_REVIEW -> TrackStatus.HeldForReview
    ApiTrackStatus.REMOVED -> TrackStatus.Removed
}

private fun ApiAnalysisStatus.toDomain(): AnalysisStatus = when (this) {
    ApiAnalysisStatus.PENDING -> AnalysisStatus.Pending
    ApiAnalysisStatus.DONE -> AnalysisStatus.Done
    ApiAnalysisStatus.FAILED -> AnalysisStatus.Failed
}

internal fun ApiTrack.toDomain(authorName: String = ""): Track = Track(
    id = id.toString(),
    title = title,
    ownerId = ownerId.toString(),
    authorName = authorName,
    durationSeconds = durationMs?.let { it / 1000.0 },
    createdAtMillis = createdAt.toInstant().toEpochMilli(),
    publishedAtMillis = publishedAt?.toInstant()?.toEpochMilli(),
    visibility = visibility.toDomain(),
    description = description,
    tags = tags,
    status = status.toDomain(),
    statusReason = statusReason,
    analysisStatus = analysisStatus.toDomain(),
    genre = effective.genre,
    style = effective.style,
    bpm = effective.bpm,
    key = analysis?.key?.let { key -> listOfNotNull(key, analysis?.scale).joinToString(" ") },
    isCorrected = overrides?.let { it.genre != null || it.style != null || it.bpm != null } ?: false,
    coverSmallUrl = media?.cover256Url,
    coverLargeUrl = media?.cover512Url,
    coverVersion = media?.coverVersion,
    peaksUrl = media?.peaksUrl,
    isCoverProcessing = coverProcessing == true,
    likes = stats.likes.coerceAtLeast(0),
    plays = stats.plays.coerceAtLeast(0),
)

/** Maps API tracks and fills in their owners' names in one go. */
internal suspend fun UserNames.named(tracks: List<ApiTrack>): List<Track> {
    val names = resolve(tracks.map { it.ownerId.toString() })
    return tracks.map { it.toDomain(names[it.ownerId.toString()].orEmpty()) }
}

internal suspend fun UserNames.named(track: ApiTrack): Track = named(listOf(track)).single()

/** [ApiResult.map] with a transformation that suspends. */
internal suspend fun <T, R> ApiResult<T>.mapAsync(transform: suspend (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(value))
    is ApiResult.Failure -> this
}
