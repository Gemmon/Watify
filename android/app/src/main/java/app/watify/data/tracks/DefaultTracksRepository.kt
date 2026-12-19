package app.watify.data.tracks

import androidx.compose.foundation.lazy.items
import app.watify.api.models.BpmAction
import app.watify.api.models.BrowseSort
import app.watify.api.models.OverridesRequest
import app.watify.api.models.Sort
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.data.Page
import app.watify.data.users.UserNames
import app.watify.data.withUuid

class DefaultTracksRepository(
    private val api: WatifyApi,
    private val names: UserNames,
    private val corrections: CorrectionsCall,
) : TracksRepository {
    override suspend fun list(
        sort: TrackSort,
        filters: TrackFilters,
        limit: Int,
        cursor: String?,
    ): ApiResult<Page<Track>> = apiCall {
        api.browse.listTracks(
            genre = filters.genre,
            style = filters.style,
            bpmMin = filters.bpmMin,
            bpmMax = filters.bpmMax,
            sort = when (sort) {
                TrackSort.New -> BrowseSort.NEW
                TrackSort.Popular -> BrowseSort.POPULAR
            },
            cursor = cursor,
            limit = limit,
        )
    }.mapAsync { Page(names.named(it.items), it.nextCursor) }

    override suspend fun search(
        query: String?,
        filters: TrackFilters,
        sort: SearchSort,
        limit: Int,
        cursor: String?,
    ): ApiResult<SearchPage> = apiCall {
        api.search.search(
            q = query,
            genre = filters.genre,
            style = filters.style,
            bpmMin = filters.bpmMin,
            bpmMax = filters.bpmMax,
            key = filters.key,
            sort = when (sort) {
                SearchSort.Relevance -> Sort.RELEVANCE
                SearchSort.New -> Sort.NEW
                SearchSort.Popular -> Sort.POPULAR
            },
            cursor = cursor,
            limit = limit,
        )
    }.mapAsync { found ->
        SearchPage(
            tracks = Page(names.named(found.tracks.items), found.tracks.nextCursor),
            users = found.users.map { FoundUser(it.id.toString(), it.displayName) },
        )
    }

    override suspend fun mine(limit: Int, cursor: String?): ApiResult<Page<Track>> =
        apiCall { api.tracks.listMyTracks(cursor = cursor, limit = limit) }
            .mapAsync { Page(names.named(it.items), it.nextCursor) }

    override suspend fun get(id: String): ApiResult<Track> = withUuid(id) { uuid ->
        apiCall { api.tracks.getTrack(uuid) }.mapAsync { names.named(it) }
    }

    override suspend fun streamLink(id: String): ApiResult<StreamLink> = withUuid(id) { uuid ->
        apiCall { api.tracks.getTrackStream(uuid) }
            .map { StreamLink(url = it.url, expiresAtMillis = it.expiresAt.toInstant().toEpochMilli()) }
    }

    override suspend fun similar(id: String, limit: Int): ApiResult<List<Track>> = withUuid(id) { uuid ->
        apiCall { api.recs.listSimilarTracks(uuid, limit) }
            .mapAsync { found -> names.named(found.items.map { it.track }) }
    }

    override suspend fun genres(): ApiResult<List<GenreInfo>> =
        apiCall { api.browse.listGenres() }.map { answer ->
            answer.genres.map { g -> GenreInfo(g.genre, g.trackCount, g.styles.map { it.style }) }
        }

    override suspend fun bpmRanges(genre: String?): ApiResult<List<BpmRange>> =
        apiCall { api.browse.listBpmBuckets(genre = genre) }.map { answer ->
            answer.buckets.map { BpmRange(it.label, it.bpmMin, it.bpmMax, it.trackCount) }
        }

    override suspend fun publish(id: String): ApiResult<Track> = withUuid(id) { uuid ->
        apiCall { api.tracks.publishTrack(uuid) }.mapAsync { names.named(it) }
    }

    override suspend fun correct(id: String, corrections: Corrections): ApiResult<Track> =
        withUuid(id) { uuid -> this.corrections.put(uuid, corrections).mapAsync { names.named(it) } }

    override suspend fun scaleBpm(id: String, double: Boolean): ApiResult<Track> = withUuid(id) { uuid ->
        val action = if (double) BpmAction.DOUBLE else BpmAction.HALF
        apiCall { api.tracks.putTrackOverrides(uuid, OverridesRequest(bpmAction = action)) }
            .mapAsync { names.named(it) }
    }

    override suspend fun clearCorrections(id: String): ApiResult<Unit> =
        withUuid(id) { uuid -> apiCall { api.tracks.deleteTrackOverrides(uuid) } }
}
