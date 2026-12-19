package app.watify.data.playlists

import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.Track
import kotlinx.coroutines.flow.Flow

/** Who may open a playlist (D-087). [Unlisted] opens for anyone with its link and is listed nowhere. */
enum class PlaylistVisibility { Public, Unlisted, Private }

/** A track on a playlist's cover (D-097); without links its cover is the one generated from its id. */
data class PlaylistCoverTrack(
    val trackId: String,
    val smallUrl: String? = null,
    val largeUrl: String? = null,
    /** See [Track.coverVersion]. */
    val version: String? = null,
)

/** Rules Y in docs/mobile/android-contract.md. */
data class Playlist(
    val id: String,
    val title: String,
    val visibility: PlaylistVisibility,
    val ownerId: String,
    /** Stored entries, including tracks this viewer may not see. */
    val trackCount: Int,
    /** Taken down by a moderator: the owner still sees it and cannot change it (Y5). */
    val isRemoved: Boolean = false,
    val createdAtMillis: Long = 0,
    val updatedAtMillis: Long = 0,
    /** The first three tracks this viewer may see, or fewer. */
    val covers: List<PlaylistCoverTrack> = emptyList(),
)

/** [position] is the API's address of this entry. It can skip numbers, so it is not a list index (Y1). */
data class PlaylistEntry(val position: Int, val track: Track)

interface PlaylistsRepository {
    /** Says that one of the user's own playlists was made, changed or deleted in this app. */
    val changes: Flow<Unit>

    suspend fun mine(limit: Int = 20, cursor: String? = null): ApiResult<Page<Playlist>>
    suspend fun ofUser(userId: String, limit: Int = 20, cursor: String? = null): ApiResult<Page<Playlist>>
    suspend fun get(id: String): ApiResult<Playlist>

    /** Every entry the viewer may see, in order. A playlist holds at most 500 tracks. */
    suspend fun entries(id: String): ApiResult<List<PlaylistEntry>>

    suspend fun create(title: String, visibility: PlaylistVisibility): ApiResult<Playlist>

    /** null leaves the field as it is. */
    suspend fun update(id: String, title: String? = null, visibility: PlaylistVisibility? = null): ApiResult<Playlist>
    suspend fun delete(id: String): ApiResult<Unit>

    /** Adds at the end and answers the position. */
    suspend fun addTrack(id: String, trackId: String): ApiResult<Int>
    suspend fun removeAt(id: String, position: Int): ApiResult<Unit>
    suspend fun move(id: String, from: Int, to: Int): ApiResult<Unit>
}
