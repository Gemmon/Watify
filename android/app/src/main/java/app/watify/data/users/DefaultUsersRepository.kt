package app.watify.data.users

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.remember
import app.watify.api.models.BrowseSort
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.data.Page
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackSort
import app.watify.data.tracks.mapAsync
import app.watify.data.tracks.named
import app.watify.data.withUuid

class DefaultUsersRepository(
    private val api: WatifyApi,
    private val names: CachedUserNames,
) : UsersRepository {
    override suspend fun profile(userId: String): ApiResult<UserProfile> = withUuid(userId) { uuid ->
        apiCall { api.follows.getUser(uuid) }.map {
            names.remember(it.id.toString(), it.displayName)
            UserProfile(it.id.toString(), it.displayName, it.followers, it.following, it.followedByMe)
        }
    }

    override suspend fun tracks(userId: String, sort: TrackSort, limit: Int, cursor: String?): ApiResult<Page<Track>> =
        withUuid(userId) { uuid ->
            val order = if (sort == TrackSort.New) BrowseSort.NEW else BrowseSort.POPULAR
            apiCall { api.browse.listUserTracks(uuid, sort = order, cursor = cursor, limit = limit) }
                .mapAsync { Page(names.named(it.items), it.nextCursor) }
        }

    override suspend fun setFollowed(userId: String, followed: Boolean): ApiResult<Unit> = withUuid(userId) { uuid ->
        apiCall { if (followed) api.follows.followUser(uuid) else api.follows.unfollowUser(uuid) }
    }

    override suspend fun follows(
        userId: String,
        list: FollowList,
        limit: Int,
        cursor: String?,
    ): ApiResult<Page<ListedUser>> = withUuid(userId) { uuid ->
        apiCall {
            when (list) {
                FollowList.Followers -> api.follows.listFollowers(uuid, cursor = cursor, limit = limit)
                FollowList.Following -> api.follows.listFollowing(uuid, cursor = cursor, limit = limit)
            }
        }.map { page -> Page(page.items.map { ListedUser(it.id.toString(), it.displayName) }, page.nextCursor) }
    }
}
