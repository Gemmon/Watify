package app.watify.data.social

import androidx.compose.foundation.lazy.items
import app.watify.api.apis.EngagementApi
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.apiCall
import app.watify.data.Page
import app.watify.data.tracks.Track
import app.watify.data.tracks.mapAsync
import app.watify.data.tracks.named
import app.watify.data.users.UserNames
import app.watify.data.withUuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DefaultLikesRepository(
    private val api: EngagementApi,
    private val names: UserNames,
    /** Id of the signed-in user, or null for a guest; a change forgets the liked ids. */
    userId: Flow<String?>,
    scope: CoroutineScope,
) : LikesRepository {
    private val _likedIds = MutableStateFlow<Set<String>?>(null)
    override val likedIds: StateFlow<Set<String>?> = _likedIds.asStateFlow()

    private val loading = Mutex()

    /** Changes made while the pages are being read; the pages may be older than these. */
    private val changes = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    @Volatile
    private var signedInAs: String? = null

    init {
        scope.launch {
            userId.distinctUntilChanged().collect { id ->
                signedInAs = id
                changes.value = emptyMap()
                _likedIds.value = null
            }
        }
    }

    override suspend fun ensureLoaded(): ApiResult<Unit> = loading.withLock {
        val user = signedInAs ?: return@withLock SIGNED_OUT
        if (_likedIds.value != null) return@withLock ApiResult.Success(Unit)
        val ids = HashSet<String>()
        var cursor: String? = null
        for (page in 0 until MAX_PAGES) {
            when (val result = apiCall { api.listMyLikes(cursor = cursor, limit = PAGE) }) {
                is ApiResult.Failure -> return@withLock result
                is ApiResult.Success -> {
                    result.value.items.mapTo(ids) { it.track.id.toString() }
                    cursor = result.value.nextCursor
                }
            }
            if (cursor == null) break
        }
        if (signedInAs != user) return@withLock SIGNED_OUT
        changes.value.forEach { (id, liked) -> if (liked) ids += id else ids -= id }
        _likedIds.value = ids
        ApiResult.Success(Unit)
    }

    override suspend fun setLiked(trackId: String, liked: Boolean): ApiResult<Unit> = withUuid(trackId) { uuid ->
        mark(trackId, liked)
        val result = apiCall { if (liked) api.likeTrack(uuid) else api.unlikeTrack(uuid) }
        if (result is ApiResult.Failure) mark(trackId, !liked)
        result
    }

    private fun mark(trackId: String, liked: Boolean) {
        changes.update { it + (trackId to liked) }
        _likedIds.update { ids -> ids?.let { if (liked) it + trackId else it - trackId } }
    }

    override suspend fun list(limit: Int, cursor: String?): ApiResult<Page<Track>> =
        apiCall { api.listMyLikes(cursor = cursor, limit = limit) }
            .mapAsync { page -> Page(names.named(page.items.map { it.track }), page.nextCursor) }

    private companion object {
        const val PAGE = 100
        const val MAX_PAGES = 20
        val SIGNED_OUT = ApiResult.Failure(ApiFailure.Http(401, null))
    }
}
