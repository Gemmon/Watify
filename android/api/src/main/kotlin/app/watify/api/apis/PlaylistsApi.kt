package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.AddTrack
import app.watify.api.models.Added
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.PagePlaylist
import app.watify.api.models.PagePlaylistEntry
import app.watify.api.models.Playlist
import app.watify.api.models.PlaylistCreate
import app.watify.api.models.PlaylistUpdate
import app.watify.api.models.Problem
import app.watify.api.models.Reorder

interface PlaylistsApi {
    /**
     * POST playlists/{playlist_id}/tracks
     * Add a track at the end
     * The track must be visible to the caller. The same track may be added again. At most 500 tracks (409).
     * Responses:
     *  - 201: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *
     * @param playlistId 
     * @param addTrack 
     * @return [Added]
     */
    @POST("playlists/{playlist_id}/tracks")
    suspend fun addPlaylistTrack(@Path("playlist_id") playlistId: java.util.UUID, @Body addTrack: AddTrack): Response<Added>

    /**
     * POST playlists
     * Create a playlist
     * Public unless &#x60;visibility&#x60; says &#x60;unlisted&#x60; or &#x60;private&#x60;. Needs accepted terms.
     * Responses:
     *  - 201: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *
     * @param playlistCreate 
     * @return [Playlist]
     */
    @POST("playlists")
    suspend fun createPlaylist(@Body playlistCreate: PlaylistCreate): Response<Playlist>

    /**
     * DELETE playlists/{playlist_id}
     * Delete a playlist
     * Owner only. A playlist a moderator removed cannot be deleted (403).
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @return [Unit]
     */
    @DELETE("playlists/{playlist_id}")
    suspend fun deletePlaylist(@Path("playlist_id") playlistId: java.util.UUID): Response<Unit>

    /**
     * GET playlists/{playlist_id}
     * Read a playlist
     * An unlisted playlist opens for anyone with its id. 404 for a private playlist of someone else, a removed one, and when either side blocked the other.
     * Responses:
     *  - 200: Successful Response
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @return [Playlist]
     */
    @GET("playlists/{playlist_id}")
    suspend fun getPlaylist(@Path("playlist_id") playlistId: java.util.UUID): Response<Playlist>

    /**
     * GET me/playlists
     * The caller&#39;s playlists, newest first
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PagePlaylist]
     */
    @GET("me/playlists")
    suspend fun listMyPlaylists(@Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PagePlaylist>

    /**
     * GET playlists/{playlist_id}/tracks
     * A playlist&#39;s tracks in order
     * Tracks the caller may not see (unpublished, private, blocked) are left out, so &#x60;position&#x60; can skip numbers.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PagePlaylistEntry]
     */
    @GET("playlists/{playlist_id}/tracks")
    suspend fun listPlaylistTracks(@Path("playlist_id") playlistId: java.util.UUID, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PagePlaylistEntry>

    /**
     * GET users/{user_id}/playlists
     * A user&#39;s public playlists, newest first
     * Unlisted and private ones only for the user themself. Empty for a user the caller cannot see (blocked either way, banned).
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 422: Validation Error
     *
     * @param userId 
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PagePlaylist]
     */
    @GET("users/{user_id}/playlists")
    suspend fun listUserPlaylists(@Path("user_id") userId: java.util.UUID, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PagePlaylist>

    /**
     * DELETE playlists/{playlist_id}/tracks/{position}
     * Remove the entry at a position
     * Later entries move up by one, so positions stay contiguous.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param playlistId 
     * @param position 
     * @return [Unit]
     */
    @DELETE("playlists/{playlist_id}/tracks/{position}")
    suspend fun removePlaylistTrack(@Path("playlist_id") playlistId: java.util.UUID, @Path("position") position: kotlin.Int): Response<Unit>

    /**
     * POST playlists/{playlist_id}/reorder
     * Move an entry to another position
     * One transaction; positions stay contiguous. 422 for a position outside the playlist.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Unprocessable Content
     *
     * @param playlistId 
     * @param reorder 
     * @return [Unit]
     */
    @POST("playlists/{playlist_id}/reorder")
    suspend fun reorderPlaylist(@Path("playlist_id") playlistId: java.util.UUID, @Body reorder: Reorder): Response<Unit>

    /**
     * PATCH playlists/{playlist_id}
     * Rename a playlist or change its visibility
     * Owner only; 404 for anyone else, 403 once a moderator removed it.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Unprocessable Content
     *
     * @param playlistId 
     * @param playlistUpdate 
     * @return [Playlist]
     */
    @PATCH("playlists/{playlist_id}")
    suspend fun updatePlaylist(@Path("playlist_id") playlistId: java.util.UUID, @Body playlistUpdate: PlaylistUpdate): Response<Playlist>

}
