package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPValidationError
import app.watify.api.models.NewReport
import app.watify.api.models.PageBlockedUser
import app.watify.api.models.PageMyReport
import app.watify.api.models.Problem
import app.watify.api.models.Report

interface ModerationApi {
    /**
     * PUT users/{user_id}/block
     * Block a user
     * Hides their content from you and yours from them, and ends follows between you. Blocking someone you already blocked changes nothing.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Content
     *
     * @param userId 
     * @return [Unit]
     */
    @PUT("users/{user_id}/block")
    suspend fun blockUser(@Path("user_id") userId: java.util.UUID): Response<Unit>

    /**
     * POST reports
     * Report a track, comment, playlist or user profile
     * The target must be visible to the caller (404 otherwise); reporting your own content answers 422. Reporting a target again while the earlier report is open answers 200 with that report instead of adding one. Moderators see the report in &#x60;GET /admin/moderation&#x60;.
     * Responses:
     *  - 201: Successful Response
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Content
     *
     * @param newReport 
     * @return [Report]
     */
    @POST("reports")
    suspend fun createReport(@Body newReport: NewReport): Response<Report>

    /**
     * GET me/blocks
     * The users you blocked, newest first
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageBlockedUser]
     */
    @GET("me/blocks")
    suspend fun listBlockedUsers(@Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageBlockedUser>

    /**
     * GET me/reports
     * Your reports, newest first, with their resolution state
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param cursor &#x60;next_cursor&#x60; from the previous page (optional)
     * @param limit Items per page (optional, default to 20)
     * @return [PageMyReport]
     */
    @GET("me/reports")
    suspend fun listMyReports(@Query("cursor") cursor: kotlin.String? = null, @Query("limit") limit: kotlin.Int? = 20): Response<PageMyReport>

    /**
     * DELETE users/{user_id}/block
     * Unblock a user
     * Unblocking someone you did not block changes nothing.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param userId 
     * @return [Unit]
     */
    @DELETE("users/{user_id}/block")
    suspend fun unblockUser(@Path("user_id") userId: java.util.UUID): Response<Unit>

}
