package app.watify.data.playlists

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import app.watify.api.apis.PlaylistsApi
import app.watify.api.models.AddTrack
import app.watify.api.models.PagePlaylist
import app.watify.api.models.Playlist as ApiPlaylist
import app.watify.api.models.PlaylistCreate
import app.watify.api.models.PlaylistUpdate
import app.watify.api.models.PlaylistVisibility as ApiPlaylistVisibility
import app.watify.api.models.Reorder
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import app.watify.data.NOT_FOUND
import app.watify.data.Page
import app.watify.data.parseUuid
import app.watify.data.tracks.named
import app.watify.data.tracks.toDomain
import app.watify.data.users.UserNames
import app.watify.data.withUuid

class DefaultPlaylistsRepository(
    private val api: PlaylistsApi,
    private val names: UserNames,
) : PlaylistsRepository {
    // One waiting signal is enough: whoever collects reads the whole list again.
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val changes: Flow<Unit> = _changes.asSharedFlow()

    private fun <T> ApiResult<T>.alsoChanged(): ApiResult<T> = also { if (it is ApiResult.Success) _changes.tryEmit(Unit) }

    override suspend fun mine(limit: Int, cursor: String?): ApiResult<Page<Playlist>> =
        apiCall { api.listMyPlaylists(cursor = cursor, limit = limit) }.map { it.toDomain() }

    override suspend fun ofUser(userId: String, limit: Int, cursor: String?): ApiResult<Page<Playlist>> =
        withUuid(userId) { uuid ->
            apiCall { api.listUserPlaylists(uuid, cursor = cursor, limit = limit) }.map { it.toDomain() }
        }

    override suspend fun get(id: String): ApiResult<Playlist> =
        withUuid(id) { uuid -> apiCall { api.getPlaylist(uuid) }.map { it.toDomain() } }

    override suspend fun entries(id: String): ApiResult<List<PlaylistEntry>> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        val found = ArrayList<app.watify.api.models.PlaylistEntry>()
        var cursor: String? = null
        do {
            when (val result = apiCall { api.listPlaylistTracks(uuid, cursor = cursor, limit = PAGE) }) {
                is ApiResult.Failure -> return result
                is ApiResult.Success -> {
                    found += result.value.items
                    cursor = result.value.nextCursor
                }
            }
        } while (cursor != null)
        val tracks = names.named(found.map { it.track })
        return ApiResult.Success(found.zip(tracks) { entry, track -> PlaylistEntry(entry.position, track) })
    }

    override suspend fun create(title: String, visibility: PlaylistVisibility): ApiResult<Playlist> =
        apiCall { api.createPlaylist(PlaylistCreate(title = title, visibility = visibility.toApi())) }
            .map { it.toDomain() }
            .alsoChanged()

    override suspend fun update(id: String, title: String?, visibility: PlaylistVisibility?): ApiResult<Playlist> =
        withUuid(id) { uuid ->
            apiCall { api.updatePlaylist(uuid, PlaylistUpdate(title = title, visibility = visibility?.toApi())) }
                .map { it.toDomain() }
        }.alsoChanged()

    override suspend fun delete(id: String): ApiResult<Unit> =
        withUuid(id) { uuid -> apiCall { api.deletePlaylist(uuid) } }.alsoChanged()

    override suspend fun addTrack(id: String, trackId: String): ApiResult<Int> = withUuid(id) { uuid ->
        withUuid(trackId) { track -> apiCall { api.addPlaylistTrack(uuid, AddTrack(track)) }.map { it.position } }
    }

    override suspend fun removeAt(id: String, position: Int): ApiResult<Unit> =
        withUuid(id) { uuid -> apiCall { api.removePlaylistTrack(uuid, position) } }

    override suspend fun move(id: String, from: Int, to: Int): ApiResult<Unit> =
        withUuid(id) { uuid -> apiCall { api.reorderPlaylist(uuid, Reorder(from = from, to = to)) } }

    private companion object {
        const val PAGE = 100
    }
}

private fun PagePlaylist.toDomain() = Page(items.map { it.toDomain() }, nextCursor)

private fun ApiPlaylist.toDomain() = Playlist(
    id = id.toString(),
    title = title,
    visibility = visibility.toDomain(),
    ownerId = ownerId.toString(),
    trackCount = trackCount,
    isRemoved = removed,
    createdAtMillis = createdAt.toInstant().toEpochMilli(),
    updatedAtMillis = updatedAt.toInstant().toEpochMilli(),
    covers = covers.orEmpty().map { PlaylistCoverTrack(it.trackId.toString(), it.cover256Url, it.cover512Url, it.coverVersion) },
)

private fun ApiPlaylistVisibility.toDomain(): PlaylistVisibility = when (this) {
    ApiPlaylistVisibility.PUBLIC -> PlaylistVisibility.Public
    ApiPlaylistVisibility.UNLISTED -> PlaylistVisibility.Unlisted
    ApiPlaylistVisibility.PRIVATE -> PlaylistVisibility.Private
}

private fun PlaylistVisibility.toApi(): ApiPlaylistVisibility = when (this) {
    PlaylistVisibility.Public -> ApiPlaylistVisibility.PUBLIC
    PlaylistVisibility.Unlisted -> ApiPlaylistVisibility.UNLISTED
    PlaylistVisibility.Private -> ApiPlaylistVisibility.PRIVATE
}
