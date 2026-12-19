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
import app.watify.api.models.GoogleConfig
import app.watify.api.models.GoogleTokenRequest
import app.watify.api.models.GoogleTokens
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
     * GET auth/google/callback
     * Google&#39;s redirect back after consent (a browser navigation)
     * Checks the &#x60;watify_google&#x60; cookie against &#x60;state&#x60;, swaps &#x60;code&#x60; for Google&#39;s ID token, signs in (linking an account with the same verified email, taking over one whose email was never confirmed, or creating one; matching by email only when Google runs the mailbox: Gmail, or a Workspace &#x60;hd&#x60; equal to the email&#39;s domain), sets the refresh cookie and redirects (302) to the page from &#x60;start&#x60; with &#x60;google&#x3D;signed-in&#x60; or &#x60;google&#x3D;new-account&#x60;. Failures redirect to &#x60;/login?google_error&#x3D;&#x60; &#x60;cancelled&#x60;, &#x60;expired&#x60;, &#x60;failed&#x60;, &#x60;email_not_verified&#x60;, &#x60;email_not_authoritative&#x60;, &#x60;banned&#x60;, &#x60;unavailable&#x60; or &#x60;rate_limited&#x60;. The flow cookie is always cleared.
     * Responses:
     *  - 302: Successful Response
     *  - 422: Unprocessable Content
     *
     * @param code Google&#39;s authorization code (optional)
     * @param state The state sent from start (optional)
     * @param error Google&#39;s error code, if any (optional)
     * @return [Unit]
     */
    @GET("auth/google/callback")
    suspend fun googleCallback(@Query("code") code: kotlin.String? = null, @Query("state") state: kotlin.String? = null, @Query("error") error: kotlin.String? = null): Response<Unit>

    /**
     * GET auth/google
     * Whether Google sign-in is offered, and Android&#39;s server client id
     * Public. The web shows its Google button only when &#x60;enabled&#x60;; Android passes &#x60;server_client_id&#x60; to Credential Manager. Cacheable for five minutes.
     * Responses:
     *  - 200: Successful Response
     *
     * @return [GoogleConfig]
     */
    @GET("auth/google")
    suspend fun googleConfig(): Response<GoogleConfig>

    /**
     * GET auth/google/start
     * Start signing in with Google (a browser navigation)
     * Redirects (302) to Google&#39;s consent page and sets the short-lived &#x60;watify_google&#x60; cookie (state, nonce, PKCE verifier). &#x60;next&#x60; is the page to return to: a path on this site, anything else means &#x60;/&#x60;. When Google sign-in is off or the client address is rate-limited, redirects to &#x60;/login?google_error&#x3D;unavailable&#x60; or &#x60;rate_limited&#x60; instead.
     * Responses:
     *  - 302: Successful Response
     *  - 422: Unprocessable Content
     *
     * @param next Path to return to after signing in (optional)
     * @return [Unit]
     */
    @GET("auth/google/start")
    suspend fun googleStart(@Query("next") next: kotlin.String? = null): Response<Unit>

    /**
     * POST auth/google/token
     * Android: sign in with a Google ID token from Credential Manager
     * Needs &#x60;X-Client: android&#x60; (400 otherwise). The ID token must be Google&#39;s, for the web or the Android client id, with a verified email. Answers like login does for Android, plus &#x60;new_account&#x60;. Problems: 401 &#x60;google-token-invalid&#x60;, 403 &#x60;google-email-not-verified&#x60;, 403 &#x60;google-email-not-authoritative&#x60; (a Google identity not yet linked whose email Google does not run: not Gmail, and no Workspace &#x60;hd&#x60; equal to its domain; sign up or sign in with email and password), 403 &#x60;account-banned&#x60; (with &#x60;banned_until&#x60; and &#x60;reason&#x60;, as login), 409 while the account is being deleted, 429, 503 &#x60;google-unavailable&#x60; when Google sign-in is off or Google cannot be reached.
     * Responses:
     *  - 200: Successful Response
     *  - 400: Bad Request
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *  - 503: Service Unavailable
     *
     * @param googleTokenRequest 
     * @return [GoogleTokens]
     */
    @POST("auth/google/token")
    suspend fun googleToken(@Body googleTokenRequest: GoogleTokenRequest): Response<GoogleTokens>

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
