package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.Accepted
import app.watify.api.models.EmailTokenRequest
import app.watify.api.models.ForgotPasswordRequest
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.LoginRequest
import app.watify.api.models.Problem
import app.watify.api.models.RefreshRequest
import app.watify.api.models.RegisterRequest
import app.watify.api.models.ResetPasswordRequest
import app.watify.api.models.Terms
import app.watify.api.models.Tokens

interface AuthApi {
    /**
     * POST auth/email/confirm
     * Confirm a new email address with the token from the link sent to it
     * The account switches to the new address; a notice goes to the old one. The link works once and expires in 24 hours (see &#x60;POST /me/email&#x60;).
     * Responses:
     *  - 204: Successful Response
     *  - 400: Bad Request
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param emailTokenRequest 
     * @return [Unit]
     */
    @POST("auth/email/confirm")
    suspend fun confirmEmailChange(@Body emailTokenRequest: EmailTokenRequest): Response<Unit>

    /**
     * GET auth/terms
     * Current terms of use version
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 404: Not Found
     *
     * @return [Terms]
     */
    @GET("auth/terms")
    suspend fun currentTerms(): Response<Terms>

    /**
     * POST auth/password/forgot
     * Email a password reset link
     * 
     * Responses:
     *  - 202: Successful Response
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param forgotPasswordRequest 
     * @return [Accepted]
     */
    @POST("auth/password/forgot")
    suspend fun forgotPassword(@Body forgotPasswordRequest: ForgotPasswordRequest): Response<Accepted>

    /**
     * POST auth/login
     * Sign in with email and password
     * After verifying the password, a restricted account receives 403 &#x60;account-banned&#x60; with &#x60;banned_until&#x60; (an ISO timestamp or null for a permanent ban) and &#x60;reason&#x60; (plain text or null). Expired suspensions lift automatically.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *  - 503: Service Unavailable
     *
     * @param loginRequest 
     * @return [Tokens]
     */
    @POST("auth/login")
    suspend fun login(@Body loginRequest: LoginRequest): Response<Tokens>

    /**
     * POST auth/logout
     * Sign out: revoke this sign-in&#39;s refresh tokens
     * 
     * Responses:
     *  - 204: Successful Response
     *  - 400: Bad Request
     *  - 422: Validation Error
     *
     * @param refreshRequest  (optional)
     * @return [Unit]
     */
    @POST("auth/logout")
    suspend fun logout(@Body refreshRequest: RefreshRequest? = null): Response<Unit>

    /**
     * POST auth/refresh
     * Swap a refresh token for a new access and refresh token
     * Each refresh token works once. Presenting a used one again signs out every session of that sign-in (the token family).
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 422: Validation Error
     *  - 429: Too Many Requests
     *  - 503: Service Unavailable
     *
     * @param refreshRequest  (optional)
     * @return [Tokens]
     */
    @POST("auth/refresh")
    suspend fun refreshTokens(@Body refreshRequest: RefreshRequest? = null): Response<Tokens>

    /**
     * POST auth/register
     * Create an account; a verification email follows
     * 
     * Responses:
     *  - 202: Successful Response
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param registerRequest 
     * @return [Accepted]
     */
    @POST("auth/register")
    suspend fun register(@Body registerRequest: RegisterRequest): Response<Accepted>

    /**
     * POST auth/password/reset
     * Set a new password with the token from the reset link; signs out everywhere
     * 
     * Responses:
     *  - 204: Successful Response
     *  - 400: Bad Request
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param resetPasswordRequest 
     * @return [Unit]
     */
    @POST("auth/password/reset")
    suspend fun resetPassword(@Body resetPasswordRequest: ResetPasswordRequest): Response<Unit>

    /**
     * POST auth/verify
     * Confirm an email address with the token from the verification link
     * 
     * Responses:
     *  - 204: Successful Response
     *  - 400: Bad Request
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param emailTokenRequest 
     * @return [Unit]
     */
    @POST("auth/verify")
    suspend fun verifyEmail(@Body emailTokenRequest: EmailTokenRequest): Response<Unit>

}
