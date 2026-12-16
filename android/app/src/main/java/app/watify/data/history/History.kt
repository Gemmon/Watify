package app.watify.data.history

import app.watify.api.apis.EngagementApi
import app.watify.core.ApiResult
import app.watify.core.network.apiCall
import app.watify.data.Page
import app.watify.data.tracks.Track
import app.watify.data.tracks.mapAsync
import app.watify.data.tracks.named
import app.watify.data.users.UserNames

/** One start of [track] by the signed-in user (#112, D-069). */
data class HistoryEntry(val playedAtMillis: Long, val track: Track) {
    /** The same track can be played more than once, so the track id alone is not unique. */
    val key: String get() = "$playedAtMillis:${track.id}"
}

interface HistoryRepository {
    /** `GET /me/history`, newest first, the last 180 days. */
    suspend fun list(limit: Int = 50, cursor: String? = null): ApiResult<Page<HistoryEntry>>
}

class DefaultHistoryRepository(
    private val api: EngagementApi,
    private val names: UserNames,
) : HistoryRepository {
    override suspend fun list(limit: Int, cursor: String?): ApiResult<Page<HistoryEntry>> =
        apiCall { api.listMyHistory(cursor = cursor, limit = limit) }
            .mapAsync { page ->
                val tracks = names.named(page.items.map { it.track })
                val entries = page.items.zip(tracks) { entry, track ->
                    HistoryEntry(entry.playedAt.toInstant().toEpochMilli(), track)
                }
                Page(entries, page.nextCursor)
            }
}
