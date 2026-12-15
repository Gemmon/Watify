package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.Health
import app.watify.api.models.Problem

interface HealthApi {
    /**
     * GET healthz
     * Process is up
     * 
     * Responses:
     *  - 200: Successful Response
     *
     * @return [Health]
     */
    @GET("healthz")
    suspend fun healthz(): Response<Health>

    /**
     * GET readyz
     * Database is reachable
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 503: Service Unavailable
     *
     * @return [Health]
     */
    @GET("readyz")
    suspend fun readyz(): Response<Health>

}
