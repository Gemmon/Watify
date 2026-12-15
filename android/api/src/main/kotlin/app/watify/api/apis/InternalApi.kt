package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.CronRun
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.Problem

interface InternalApi {
    /**
     * POST internal/cron
     * Enqueue the periodic jobs and wake the worker
     * 
     * Responses:
     *  - 202: Successful Response
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *
     * @param xCronSecret CRON_SHARED_SECRET (optional)
     * @return [CronRun]
     */
    @POST("internal/cron")
    suspend fun runCron(@Header("x-cron-secret") xCronSecret: kotlin.String? = null): Response<CronRun>

}
