package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.ActionRequest
import app.watify.api.models.ActionResult
import app.watify.api.models.AdminUserDetail
import app.watify.api.models.BackfillRequest
import app.watify.api.models.BackfillStarted
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.PageDirectoryUser
import app.watify.api.models.PageQueueItem
import app.watify.api.models.Problem
import app.watify.api.models.Role
import app.watify.api.models.RoleChange
import app.watify.api.models.Status
import app.watify.api.models.SuspendResult

interface AdminApi {
    /**
     * POST admin/moderation/{target_id}/actions
     * Act on a track, comment, playlist or user
     * &#x60;remove&#x60; and &#x60;restore&#x60; apply to tracks, comments and playlists (restoring a held track clears the hold; &#x60;restore&#x60; on a user lifts a ban); &#x60;clear_profile&#x60; clears a user&#39;s bio and avatar; &#x60;warn&#x60; is recorded only; &#x60;ban&#x60; is permanent and &#x60;suspend&#x60; is timed; &#x60;uphold_copyright_strike&#x60; records a strike against the track&#39;s owner, removes the track, and bans uploads at the third strike. 422 when the action does not fit the target type, 404 for an unknown target, 409 when the target is not in a state the action needs.
     * Responses:
     *  - 200: Successful Response
     *  - 201: Suspension created
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *
     * @param targetId 
     * @param actionRequest 
     * @return [ActionResult]
     */
    @POST("admin/moderation/{target_id}/actions")
    suspend fun applyModerationAction(@Path("target_id") targetId: java.util.UUID, @Body actionRequest: ActionRequest): Response<ActionResult>

    /**
     * GET admin/users/{user_id}
     * An account, its tracks by state, reports and moderation history
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param userId 
     * @param reportsCursor  (optional)
     * @param historyCursor  (optional)
     * @return [AdminUserDetail]
     */
    @GET("admin/users/{user_id}")
    suspend fun getAdminUser(@Path("user_id") userId: java.util.UUID, @Query("reports_cursor") reportsCursor: kotlin.String? = null, @Query("history_cursor") historyCursor: kotlin.String? = null): Response<AdminUserDetail>

    /**
     * GET admin/users
     * Search the account directory by display name or exact email
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *
     * @param q  (optional, default to "")
     * @param status  (optional)
     * @param role  (optional)
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageDirectoryUser]
     */
    @GET("admin/users")
    suspend fun listAdminUsers(@Query("q") q: kotlin.String? = "", @Query("status") status: Status? = null, @Query("role") role: Role? = null, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageDirectoryUser>


    /**
    * enum for parameter state
    */
    @Serializable
    enum class StateListModerationQueue(val value: kotlin.String) {
        @SerialName(value = "open") OPEN("open"),
        @SerialName(value = "resolved") RESOLVED("resolved")
    }

    /**
     * GET admin/moderation
     * The moderation queue: open reports and held-for-review tracks
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Validation Error
     *
     * @param state &#x60;open&#x60; (default): reports to answer and held tracks; &#x60;resolved&#x60;: past reports (optional, default to State.OPEN)
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageQueueItem]
     */
    @GET("admin/moderation")
    suspend fun listModerationQueue(@Query("state") state: StateListModerationQueue? = StateListModerationQueue.OPEN, @Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageQueueItem>

    /**
     * PUT admin/users/{user_id}/role
     * Promote or demote an administrator
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *
     * @param userId 
     * @param roleChange 
     * @return [RoleChange]
     */
    @PUT("admin/users/{user_id}/role")
    suspend fun setAdminUserRole(@Path("user_id") userId: java.util.UUID, @Body roleChange: RoleChange): Response<RoleChange>

    /**
     * POST admin/analysis/backfill
     * Backfill an analyzer version over existing tracks
     * Queues &#x60;analysis.backfill&#x60;, which analyses tracks that have a stream and no row of &#x60;version&#x60; from their stream files, &#x60;batch_size&#x60; at a time, and queues itself again until none remain. Repeating the call resumes it; tracks already done are skipped. Reads keep showing &#x60;ACTIVE_ANALYZER_VERSION&#x60;; 422 for a version no analyzer has.
     * Responses:
     *  - 202: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *
     * @param backfillRequest 
     * @return [BackfillStarted]
     */
    @POST("admin/analysis/backfill")
    suspend fun startAnalysisBackfill(@Body backfillRequest: BackfillRequest): Response<BackfillStarted>

}
