package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPError
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.PlaylistPage
import app.watify.api.models.RecordingPage
import app.watify.api.models.UserProfile

interface UsersApi {
    /**
     * GET users/{user_id}
     * Get User Profile
     * Publiczny profil: nazwa, data dołączenia, liczba publicznych nagrań. Bez e-maila.
     * Responses:
     *  - 200: Successful Response
     *  - 404: User not found
     *  - 422: Validation Error
     *
     * @param userId 
     * @return [UserProfile]
     */
    @GET("users/{user_id}")
    suspend fun getUserProfileUsersUserIdGet(@Path("user_id") userId: java.util.UUID): Response<UserProfile>

    /**
     * GET users/{user_id}/playlists
     * List User Playlists
     * Playlisty użytkownika od najnowszych. Właściciel (z tokenem) widzi też swoje &#x60;unlisted&#x60;. docs/playlists-spec.md (PU1–PU13).
     * Responses:
     *  - 200: Successful Response
     *  - 404: User not found
     *  - 422: Validation Error
     *
     * @param userId 
     * @param limit  (optional, default to 20)
     * @param offset  (optional, default to 0)
     * @param contains Id nagrania — wypełnia &#x60;contains_item_id&#x60; w każdej playliście (optional)
     * @return [PlaylistPage]
     */
    @GET("users/{user_id}/playlists")
    suspend fun listUserPlaylistsUsersUserIdPlaylistsGet(@Path("user_id") userId: java.util.UUID, @Query("limit") limit: kotlin.Int? = 20, @Query("offset") offset: kotlin.Int? = 0, @Query("contains") contains: java.util.UUID? = null): Response<PlaylistPage>

    /**
     * GET users/{user_id}/recordings
     * List User Recordings
     * Nagrania użytkownika od najnowszych. Właściciel (z tokenem) widzi też swoje &#x60;unlisted&#x60;.
     * Responses:
     *  - 200: Successful Response
     *  - 404: User not found
     *  - 422: Validation Error
     *
     * @param userId 
     * @param limit  (optional, default to 20)
     * @param offset  (optional, default to 0)
     * @return [RecordingPage]
     */
    @GET("users/{user_id}/recordings")
    suspend fun listUserRecordingsUsersUserIdRecordingsGet(@Path("user_id") userId: java.util.UUID, @Query("limit") limit: kotlin.Int? = 20, @Query("offset") offset: kotlin.Int? = 0): Response<RecordingPage>

}
