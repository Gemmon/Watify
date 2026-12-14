package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HealthResponse

interface DefaultApi {
    /**
     * GET health
     * Health
     * 
     * Responses:
     *  - 200: Successful Response
     *
     * @return [HealthResponse]
     */
    @GET("health")
    suspend fun healthHealthGet(): Response<HealthResponse>

}
