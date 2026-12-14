package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPValidationError
import app.watify.api.models.PageFollowedUser
import app.watify.api.models.PageTrack
import app.watify.api.models.Problem
import app.watify.api.models.Profile

interface FollowsApi {
    /**
     * PUT users/{user_id}/follow
     * Follow a user
     * Idempotent: following a followed user changes nothing. 404 for a user the caller may not see (unknown, banned, deleted or blocked either way); 422 for yourself. Blocking a user ends follows between the two.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Content
     *
     * @param userId 
     * @return [Unit]
     */
    @PUT("users/{user_id}/follow")
    suspend fun followUser(@Path("user_id") userId: java.util.UUID): Response<Unit>

    /**
     * GET me/feed
     * New tracks of the users the caller follows, newest first
     * Published public tracks only, by &#x60;published_at&#x60; with keyset pagination. Tracks of blocked, banned or deleted users and tracks made private or removed are left out.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageTrack]
     */
    @GET("me/feed")
    suspend fun getMyFeed(@Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageTrack>

    /**
     * GET users/{user_id}
     * A user&#39;s public profile
     * Display name, follower and following counts (users the caller may see) and whether the caller follows them. Uploads are &#x60;GET /users/{id}/tracks&#x60;, public playlists &#x60;GET /users/{id}/playlists&#x60;. 404 for a user the caller may not see. Signed-out callers allowed.
     * Responses:
     *  - 200: Successful Response
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param userId 
     * @return [Profile]
     */
    @GET("users/{user_id}")
    suspend fun getUser(@Path("user_id") userId: java.util.UUID): Response<Profile>

    /**
     * GET users/{user_id}/followers
     * A user&#39;s followers, newest follow first
     * Users the caller blocked or who blocked the caller, and banned or deleted users, are left out. 404 for a user the caller may not see. Signed-out callers allowed.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param userId 
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageFollowedUser]
     */
    @GET("users/{user_id}/followers")
    suspend fun listFollowers(@Path("user_id") userId: java.util.UUID, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageFollowedUser>

    /**
     * GET users/{user_id}/following
     * The users a user follows, newest follow first
     * Same visibility rules as the follower list.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param userId 
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageFollowedUser]
     */
    @GET("users/{user_id}/following")
    suspend fun listFollowing(@Path("user_id") userId: java.util.UUID, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageFollowedUser>

    /**
     * DELETE users/{user_id}/follow
     * Unfollow a user
     * Idempotent: 204 whether or not the user was followed.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param userId 
     * @return [Unit]
     */
    @DELETE("users/{user_id}/follow")
    suspend fun unfollowUser(@Path("user_id") userId: java.util.UUID): Response<Unit>

}
