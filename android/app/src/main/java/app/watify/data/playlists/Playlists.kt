package app.watify.data.playlists

import app.watify.core.ApiResult
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility

// Playlisty — sekcja „Playlisty, menu i motyw” w docs/mobile-spec.md (API: docs/playlists-spec.md).

/** Playlista bez wpisów (`PlaylistSummary` z API). */
data class PlaylistSummary(
    val id: String,
    val name: String,
    /** null = brak opisu. */
    val description: String?,
    val visibility: Visibility,
    /** `owner.id`. */
    val ownerId: String,
    /** `owner.display_name`. */
    val ownerName: String,
    val createdAtMillis: Long,
    /** Liczba wpisów (także po usuniętych nagraniach). */
    val itemCount: Int,
    /** Id wpisu z nagraniem z parametru `contains`; null = nagrania nie ma w playliście (albo bez `contains`). */
    val containsItemId: String? = null,
)

/** Wpis playlisty (`PlaylistItemOut`). [recording] == null — nagranie usunięto („Nagranie zostało usunięte”). */
data class PlaylistEntry(val id: String, val recording: Recording?)

/** Playlista z wpisami w kolejności playlisty (`PlaylistOut`). */
data class Playlist(
    val id: String,
    val name: String,
    val description: String?,
    val visibility: Visibility,
    val ownerId: String,
    val ownerName: String,
    val createdAtMillis: Long,
    val itemCount: Int,
    val items: List<PlaylistEntry>,
)

data class PlaylistPage(val items: List<PlaylistSummary>, val total: Int, val offset: Int)

interface PlaylistsRepository {
    /** GET /users/{userId}/playlists?limit=&offset=[&contains=] — właściciel ze swoim tokenem dostaje też `unlisted`. */
    suspend fun listForUser(userId: String, limit: Int, offset: Int, contains: String? = null): ApiResult<PlaylistPage>

    /** GET /playlists/{id}. */
    suspend fun get(id: String): ApiResult<Playlist>

    /** POST /playlists — [name] i [description] wysyłane bez zmian (sprawdzone wcześniej); null = bez opisu. */
    suspend fun create(name: String, description: String?, visibility: Visibility): ApiResult<PlaylistSummary>

    /** PATCH /playlists/{id}; null = pole bez zmiany; [description] `""` usuwa opis. */
    suspend fun update(id: String, name: String?, description: String?, visibility: Visibility?): ApiResult<PlaylistSummary>

    /** DELETE /playlists/{id}; sukces = 204. */
    suspend fun delete(id: String): ApiResult<Unit>

    /** POST /playlists/{playlistId}/items z `{"recording_id": recordingId}`; 201 → wpis. */
    suspend fun addItem(playlistId: String, recordingId: String): ApiResult<PlaylistEntry>

    /** DELETE /playlists/{playlistId}/items/{itemId}; sukces = 204. */
    suspend fun removeItem(playlistId: String, itemId: String): ApiResult<Unit>

    /** PUT /playlists/{playlistId}/order z `{"item_ids": [...]}` (pełna lista id wpisów). */
    suspend fun reorder(playlistId: String, itemIds: List<String>): ApiResult<Playlist>
}
