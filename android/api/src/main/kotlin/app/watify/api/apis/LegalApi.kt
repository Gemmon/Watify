package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.AcceptTermsRequest
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.LegalDocument
import app.watify.api.models.Problem

interface LegalApi {
    /**
     * POST me/terms
     * Accept the current terms version
     * Records that the signed-in user accepted the current version, which unlocks the posting endpoints again after a new version was published.
     * Responses:
     *  - 204: Successful Response
     *  - 401: Unauthorized
     *  - 409: Conflict
     *  - 422: Validation Error
     *
     * @param acceptTermsRequest 
     * @return [Unit]
     */
    @POST("me/terms")
    suspend fun acceptTerms(@Body acceptTermsRequest: AcceptTermsRequest): Response<Unit>

    /**
     * GET legal/{doc}
     * The current version of the terms, privacy policy or copyright policy
     * &#x60;doc&#x60; is one of: terms, privacy, copyright. Markdown, versioned with the terms.
     * Responses:
     *  - 200: Successful Response
     *  - 404: Not Found
     *  - 422: Validation Error
     *
     * @param doc 
     * @return [LegalDocument]
     */
    @GET("legal/{doc}")
    suspend fun getLegalDocument(@Path("doc") doc: kotlin.String): Response<LegalDocument>

}
