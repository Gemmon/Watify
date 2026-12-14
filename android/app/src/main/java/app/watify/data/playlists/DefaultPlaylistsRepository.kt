package app.watify.data.playlists

import app.watify.api.apis.PlaylistsApi
import app.watify.api.apis.UsersApi
import app.watify.api.models.PlaylistAddIn
import app.watify.api.models.PlaylistCreate
import app.watify.api.models.PlaylistItemOut
import app.watify.api.models.PlaylistOrderIn
import app.watify.api.models.PlaylistOut
import app.watify.api.models.PlaylistUpdate
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import app.watify.data.recordings.Visibility
import app.watify.data.recordings.toDomain
import java.util.UUID
import app.watify.api.models.PlaylistPage as ApiPlaylistPage
import app.watify.api.models.PlaylistSummary as ApiPlaylistSummary

/** RP40–RP52 w docs/mobile-spec.md. */
class DefaultPlaylistsRepository(
    private val api: PlaylistsApi,
    private val users: UsersApi,
) : PlaylistsRepository {
    /** RP40–RP41, RP51–RP52: `contains` pominięte, gdy null. */
    override suspend fun listForUser(userId: String, limit: Int, offset: Int, contains: String?): ApiResult<PlaylistPage> {
        val userUuid = parseUuid(userId) ?: return NOT_FOUND
        val containsUuid = if (contains == null) null else parseUuid(contains) ?: return NOT_FOUND
        return apiCall {
            users.listUserPlaylistsUsersUserIdPlaylistsGet(userUuid, limit = limit, offset = offset, contains = containsUuid)
        }.map { it.toDomain() }
    }

    /** RP42. */
    override suspend fun get(id: String): ApiResult<Playlist> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        return apiCall { api.getPlaylistPlaylistsPlaylistIdGet(uuid) }.map { it.toDomain() }
    }

    /** RP43: teksty bez zmian (sprawdza je ViewModel). */
    override suspend fun create(name: String, description: String?, visibility: Visibility): ApiResult<PlaylistSummary> {
        val body = PlaylistCreate(
            name = name,
            description = description,
            visibility = when (visibility) {
                Visibility.Public -> PlaylistCreate.Visibility.PUBLIC
                Visibility.Unlisted -> PlaylistCreate.Visibility.UNLISTED
            },
        )
        return apiCall { api.createPlaylistPlaylistsPost(body) }.map { it.toDomain() }
    }

    /** RP44: null = bez zmiany; `description = ""` idzie jako pusty napis (usuwa opis). */
    override suspend fun update(
        id: String,
        name: String?,
        description: String?,
        visibility: Visibility?,
    ): ApiResult<PlaylistSummary> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        val body = PlaylistUpdate(
            name = name,
            description = description,
            visibility = when (visibility) {
                null -> null
                Visibility.Public -> PlaylistUpdate.Visibility.PUBLIC
                Visibility.Unlisted -> PlaylistUpdate.Visibility.UNLISTED
            },
        )
        return apiCall { api.updatePlaylistPlaylistsPlaylistIdPatch(uuid, body) }.map { it.toDomain() }
    }

    /** RP45: 204 → `Success(Unit)`. */
    override suspend fun delete(id: String): ApiResult<Unit> {
        val uuid = parseUuid(id) ?: return NOT_FOUND
        return apiCall { api.deletePlaylistPlaylistsPlaylistIdDelete(uuid) }
    }

    /** RP46–RP47. */
    override suspend fun addItem(playlistId: String, recordingId: String): ApiResult<PlaylistEntry> {
        val playlistUuid = parseUuid(playlistId) ?: return NOT_FOUND
        val recordingUuid = parseUuid(recordingId) ?: return NOT_FOUND
        return apiCall {
            api.addPlaylistItemPlaylistsPlaylistIdItemsPost(playlistUuid, PlaylistAddIn(recordingId = recordingUuid))
        }.map { it.toDomain() }
    }

    /** RP48: 204 → `Success(Unit)`. */
    override suspend fun removeItem(playlistId: String, itemId: String): ApiResult<Unit> {
        val playlistUuid = parseUuid(playlistId) ?: return NOT_FOUND
        val itemUuid = parseUuid(itemId) ?: return NOT_FOUND
        return apiCall { api.deletePlaylistItemPlaylistsPlaylistIdItemsItemIdDelete(playlistUuid, itemUuid) }
    }

    /** RP49–RP50: id wpisów w podanej kolejności. */
    override suspend fun reorder(playlistId: String, itemIds: List<String>): ApiResult<Playlist> {
        val playlistUuid = parseUuid(playlistId) ?: return NOT_FOUND
        val itemUuids = itemIds.map { parseUuid(it) ?: return NOT_FOUND }
        return apiCall {
            api.reorderPlaylistPlaylistsPlaylistIdOrderPut(playlistUuid, PlaylistOrderIn(itemIds = itemUuids))
        }.map { it.toDomain() }
    }

    private companion object {
        // Nie-UUID: backend odpowiedziałby 422 — dla użytkownika to brak playlisty/wpisu (RP51).
        val NOT_FOUND = ApiResult.Failure(ApiFailure.Http(404, null))

        // Ten sam ścisły wzorzec co w pozostałych repozytoriach (UUID.fromString jest zbyt pobłażliwe).
        val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun parseUuid(id: String): UUID? = if (UUID_REGEX.matches(id)) UUID.fromString(id) else null

        fun ApiPlaylistSummary.toDomain() = PlaylistSummary(
            id = id.toString(),
            name = name,
            description = description,
            visibility = when (visibility) {
                ApiPlaylistSummary.Visibility.PUBLIC -> Visibility.Public
                ApiPlaylistSummary.Visibility.UNLISTED -> Visibility.Unlisted
            },
            ownerId = owner.id.toString(),
            ownerName = owner.displayName,
            createdAtMillis = createdAt.toInstant().toEpochMilli(),
            itemCount = itemCount,
            containsItemId = containsItemId?.toString(),
        )

        fun ApiPlaylistPage.toDomain() =
            PlaylistPage(items = items.map { it.toDomain() }, total = total, offset = offset)

        fun PlaylistItemOut.toDomain() = PlaylistEntry(id = id.toString(), recording = recording?.toDomain())

        fun PlaylistOut.toDomain() = Playlist(
            id = id.toString(),
            name = name,
            description = description,
            visibility = when (visibility) {
                PlaylistOut.Visibility.PUBLIC -> Visibility.Public
                PlaylistOut.Visibility.UNLISTED -> Visibility.Unlisted
            },
            ownerId = owner.id.toString(),
            ownerName = owner.displayName,
            createdAtMillis = createdAt.toInstant().toEpochMilli(),
            itemCount = itemCount,
            items = items.map { it.toDomain() },
        )
    }
}
