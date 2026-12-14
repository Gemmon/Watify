package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPError
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.PlaylistAddIn
import app.watify.api.models.PlaylistCreate
import app.watify.api.models.PlaylistItemOut
import app.watify.api.models.PlaylistOrderIn
import app.watify.api.models.PlaylistOut
import app.watify.api.models.PlaylistSummary
import app.watify.api.models.PlaylistUpdate

interface PlaylistsApi {
    /**
     * POST playlists/{playlist_id}/items
     * Add Playlist Item
     * Dodaje nagranie na koniec playlisty — wyłącznie właściciel. (PI1–PI11)
     * Responses:
     *  - 201: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only edit your own playlists
     *  - 404: Playlist not found / Recording not found
     *  - 409: Recording already in playlist / Playlist is full
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @param playlistAddIn 
     * @return [PlaylistItemOut]
     */
    @POST("playlists/{playlist_id}/items")
    suspend fun addPlaylistItemPlaylistsPlaylistIdItemsPost(@Path("playlist_id") playlistId: java.util.UUID, @Body playlistAddIn: PlaylistAddIn): Response<PlaylistItemOut>

    /**
     * POST playlists
     * Create Playlist
     * Tworzy playlistę zalogowanego użytkownika. docs/playlists-spec.md (PL1–PL9).
     * Responses:
     *  - 201: Successful Response
     *  - 401: Not authenticated
     *  - 422: Validation Error
     *
     * @param playlistCreate 
     * @return [PlaylistSummary]
     */
    @POST("playlists")
    suspend fun createPlaylistPlaylistsPost(@Body playlistCreate: PlaylistCreate): Response<PlaylistSummary>

    /**
     * DELETE playlists/{playlist_id}/items/{item_id}
     * Delete Playlist Item
     * Usuwa wpis z playlisty (nagranie zostaje) — wyłącznie właściciel. (PI20–PI24)
     * Responses:
     *  - 204: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only edit your own playlists
     *  - 404: Playlist not found / Playlist item not found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @param itemId 
     * @return [Unit]
     */
    @DELETE("playlists/{playlist_id}/items/{item_id}")
    suspend fun deletePlaylistItemPlaylistsPlaylistIdItemsItemIdDelete(@Path("playlist_id") playlistId: java.util.UUID, @Path("item_id") itemId: java.util.UUID): Response<Unit>

    /**
     * DELETE playlists/{playlist_id}
     * Delete Playlist
     * Usuwa playlistę i jej wpisy (nagrania zostają) — właściciel lub administrator. (PL30–PL34, PA1)
     * Responses:
     *  - 204: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only delete your own playlists
     *  - 404: Playlist not found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @return [Unit]
     */
    @DELETE("playlists/{playlist_id}")
    suspend fun deletePlaylistPlaylistsPlaylistIdDelete(@Path("playlist_id") playlistId: java.util.UUID): Response<Unit>

    /**
     * GET playlists/{playlist_id}
     * Get Playlist
     * Playlista ze wszystkimi wpisami w kolejności; &#x60;unlisted&#x60; dostępna z linku. docs/playlists-spec.md (PL10–PL16).
     * Responses:
     *  - 200: Successful Response
     *  - 404: Playlist not found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @return [PlaylistOut]
     */
    @GET("playlists/{playlist_id}")
    suspend fun getPlaylistPlaylistsPlaylistIdGet(@Path("playlist_id") playlistId: java.util.UUID): Response<PlaylistOut>

    /**
     * PUT playlists/{playlist_id}/order
     * Reorder Playlist
     * Nowa kolejność — permutacja id wszystkich wpisów. (PI30–PI40)
     * Responses:
     *  - 200: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only edit your own playlists
     *  - 404: Playlist not found
     *  - 409: Order must list every playlist item exactly once
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @param playlistOrderIn 
     * @return [PlaylistOut]
     */
    @PUT("playlists/{playlist_id}/order")
    suspend fun reorderPlaylistPlaylistsPlaylistIdOrderPut(@Path("playlist_id") playlistId: java.util.UUID, @Body playlistOrderIn: PlaylistOrderIn): Response<PlaylistOut>

    /**
     * PATCH playlists/{playlist_id}
     * Update Playlist
     * Zmiana nazwy, opisu i/lub widoczności — wyłącznie właściciel. (PL20–PL29)
     * Responses:
     *  - 200: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only edit your own playlists
     *  - 404: Playlist not found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @param playlistUpdate 
     * @return [PlaylistSummary]
     */
    @PATCH("playlists/{playlist_id}")
    suspend fun updatePlaylistPlaylistsPlaylistIdPatch(@Path("playlist_id") playlistId: java.util.UUID, @Body playlistUpdate: PlaylistUpdate): Response<PlaylistSummary>

}
