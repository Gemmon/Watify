package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.Problem
import app.watify.api.models.SearchResults
import app.watify.api.models.Sort

interface SearchApi {
    /**
     * GET search
     * Search tracks and users, with typo tolerance and filters
     * &#x60;q&#x60; matches title, artist, tags, genre and style, and tolerates typos (&#x60;tehcno&#x60; finds &#x60;techno&#x60;). The filters are exact on the effective value: the uploader&#39;s correction where there is one, else the analysis. Without &#x60;q&#x60;, the tracks are the filtered list, newest first. Only published public tracks are returned, and never those of users the caller blocked or who blocked the caller. Sorts: &#x60;relevance&#x60; (exact word matches before typo matches), &#x60;new&#x60;, &#x60;popular&#x60; (plays of 30 s or more).
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Unprocessable Content
     *
     * @param q Words to search for; typos are fine (optional)
     * @param genre Exact genre, case-insensitive (&#x60;Electronic&#x60;) (optional)
     * @param style Exact style, case-insensitive (&#x60;Techno&#x60;) (optional)
     * @param bpmMin Lowest BPM, inclusive (optional)
     * @param bpmMax Highest BPM, inclusive (optional)
     * @param key Musical key from the analysis: &#x60;A&#x60;, &#x60;C#&#x60;, &#x60;Bb&#x60;, or with a scale (&#x60;A minor&#x60;); a sharp also matches its flat (optional)
     * @param sort Order of the tracks (optional)
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [SearchResults]
     */
    @GET("search")
    suspend fun search(@Query("q") q: kotlin.String? = null, @Query("genre") genre: kotlin.String? = null, @Query("style") style: kotlin.String? = null, @Query("bpm_min") bpmMin: kotlin.Double? = null, @Query("bpm_max") bpmMax: kotlin.Double? = null, @Query("key") key: kotlin.String? = null, @Query("sort") sort: Sort? = null, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<SearchResults>

}
