package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.BpmBuckets
import app.watify.api.models.BrowseSort
import app.watify.api.models.Genres
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.PageTrack
import app.watify.api.models.Problem

interface BrowseApi {
    /**
     * GET bpm-buckets
     * Track counts per BPM bucket
     * Under 80, 80-99, 100-119, 120-139, 140-159 and 160+ by effective BPM, optionally within a genre and style. Counts what the caller may see. List a bucket with &#x60;GET /tracks?bpm_min&#x3D;&amp;bpm_max&#x3D;&#x60; using its bounds. A track with the octave flag is counted at its stored BPM only; clients show the half or double value next to it.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param genre Exact genre, case-insensitive (optional)
     * @param style Exact style, case-insensitive (optional)
     * @return [BpmBuckets]
     */
    @GET("bpm-buckets")
    suspend fun listBpmBuckets(@Query("genre") genre: kotlin.String? = null, @Query("style") style: kotlin.String? = null): Response<BpmBuckets>

    /**
     * GET genres
     * The 15 top-level genres with their styles and track counts
     * Counts are of published public tracks by effective genre and style (the uploader&#39;s correction, else the analysis). Cached for a minute; the same for everyone.
     * Responses:
     *  - 200: Successful Response
     *
     * @return [Genres]
     */
    @GET("genres")
    suspend fun listGenres(): Response<Genres>

    /**
     * GET tracks
     * Published tracks by genre, style and BPM range
     * The filtered list without a text query: exact genre and style, inclusive BPM range, all on the effective values (the uploader&#39;s correction, else the analysis). Only published public tracks, never those of users the caller blocked or who blocked the caller. Sorts: &#x60;new&#x60; (published, newest first) or &#x60;popular&#x60; (plays of 30 s or more).
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Unprocessable Content
     *
     * @param genre Exact genre, case-insensitive (optional)
     * @param style Exact style, case-insensitive (optional)
     * @param bpmMin Lowest BPM, inclusive (optional)
     * @param bpmMax Highest BPM, inclusive (optional)
     * @param sort Order of the tracks (optional)
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageTrack]
     */
    @GET("tracks")
    suspend fun listTracks(@Query("genre") genre: kotlin.String? = null, @Query("style") style: kotlin.String? = null, @Query("bpm_min") bpmMin: kotlin.Double? = null, @Query("bpm_max") bpmMax: kotlin.Double? = null, @Query("sort") sort: BrowseSort? = null, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageTrack>

    /**
     * GET users/{user_id}/tracks
     * A user&#39;s published tracks, newest first or most played first
     * The uploads on a profile page: published public tracks of one user, as in &#x60;GET /tracks&#x60;. 404 for a user the caller may not see. Signed-out callers allowed.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param userId 
     * @param sort Order of the tracks (optional)
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageTrack]
     */
    @GET("users/{user_id}/tracks")
    suspend fun listUserTracks(@Path("user_id") userId: java.util.UUID, @Query("sort") sort: BrowseSort? = null, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageTrack>

}
