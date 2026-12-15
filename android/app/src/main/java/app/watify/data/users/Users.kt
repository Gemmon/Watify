package app.watify.data.users

import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackSort

/** A public profile. The API has no bio, avatar or track count for other people. */
data class UserProfile(
    val id: String,
    val displayName: String,
    val followers: Int,
    val following: Int,
    val followedByMe: Boolean,
)

/** One row of followers, following or blocked users. */
data class ListedUser(val id: String, val displayName: String)

enum class FollowList { Followers, Following }

interface UsersRepository {
    suspend fun profile(userId: String): ApiResult<UserProfile>
    suspend fun tracks(
        userId: String,
        sort: TrackSort = TrackSort.New,
        limit: Int = 20,
        cursor: String? = null,
    ): ApiResult<Page<Track>>

    suspend fun setFollowed(userId: String, followed: Boolean): ApiResult<Unit>
    suspend fun follows(userId: String, list: FollowList, limit: Int = 20, cursor: String? = null): ApiResult<Page<ListedUser>>
}
