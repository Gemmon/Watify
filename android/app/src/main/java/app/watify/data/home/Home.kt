package app.watify.data.home

import androidx.compose.foundation.lazy.items
import app.watify.api.models.OnboardingGenres
import app.watify.api.models.RecommendationShelfName
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.data.Page
import app.watify.data.tracks.Track
import app.watify.data.tracks.mapAsync
import app.watify.data.tracks.named
import app.watify.data.users.UserNames

/** [source] is the listen-event source of a play from the shelf (E4). */
enum class ShelfKind(val source: String) {
    ForYou("recs:for_you"),
    BecauseYouListened("recs:because_you_listened"),
    PopularInGenres("recs:popular_in_genres"),
}

/** [because] is the title of the track the shelf starts from, only for [ShelfKind.BecauseYouListened]. */
data class Shelf(val kind: ShelfKind, val tracks: List<Track>, val because: String? = null)

/** What the home screen shows to a signed-in user. */
interface HomeRepository {
    suspend fun shelf(kind: ShelfKind, limit: Int = 20): ApiResult<Shelf>

    /** New uploads of followed users. */
    suspend fun feed(limit: Int = 20, cursor: String? = null): ApiResult<Page<Track>>
    suspend fun onboardingGenres(): ApiResult<List<String>>

    /** At least [MIN_GENRES] genres, or the API answers 422. */
    suspend fun setOnboardingGenres(genres: List<String>): ApiResult<List<String>>

    companion object {
        const val MIN_GENRES = 3
    }
}

class DefaultHomeRepository(private val api: WatifyApi, private val names: UserNames) : HomeRepository {
    override suspend fun shelf(kind: ShelfKind, limit: Int): ApiResult<Shelf> {
        val name = when (kind) {
            ShelfKind.ForYou -> RecommendationShelfName.FOR_YOU
            ShelfKind.BecauseYouListened -> RecommendationShelfName.BECAUSE_YOU_LISTENED
            ShelfKind.PopularInGenres -> RecommendationShelfName.POPULAR_IN_GENRES
        }
        return apiCall { api.recs.getRecommendations(shelf = name, limit = limit) }.mapAsync { answer ->
            Shelf(kind, names.named(answer.items.map { it.track }), answer.because?.title)
        }
    }

    override suspend fun feed(limit: Int, cursor: String?): ApiResult<Page<Track>> =
        apiCall { api.follows.getMyFeed(cursor = cursor, limit = limit) }
            .mapAsync { Page(names.named(it.items), it.nextCursor) }

    override suspend fun onboardingGenres(): ApiResult<List<String>> =
        apiCall { api.recs.getOnboardingGenres() }.map { it.genres }

    override suspend fun setOnboardingGenres(genres: List<String>): ApiResult<List<String>> =
        apiCall { api.recs.setOnboardingGenres(OnboardingGenres(genres)) }.map { it.genres }
}
