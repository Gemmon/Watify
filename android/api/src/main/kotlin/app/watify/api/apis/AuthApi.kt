package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.AuthOut
import app.watify.api.models.HTTPError
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.LoginIn
import app.watify.api.models.RegisterIn
import app.watify.api.models.UserMe

interface AuthApi {
    /**
     * POST auth/login
     * Login
     * Loguje i zwraca nowy token sesji.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Invalid email or password
     *  - 429: Too many failed login attempts (see Retry-After header)
     *  - 422: Validation Error
     *
     * @param loginIn 
     * @return [AuthOut]
     */
    @POST("auth/login")
    suspend fun loginAuthLoginPost(@Body loginIn: LoginIn): Response<AuthOut>

    /**
     * POST auth/logout
     * Logout
     * Unieważnia bieżący token sesji (inne sesje użytkownika pozostają ważne).
     * Responses:
     *  - 204: Successful Response
     *  - 401: Missing, invalid, expired or revoked token
     *
     * @return [Unit]
     */
    @POST("auth/logout")
    suspend fun logoutAuthLogoutPost(): Response<Unit>

    /**
     * GET auth/me
     * Me
     * Dane zalogowanego użytkownika.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Missing, invalid, expired or revoked token
     *
     * @return [UserMe]
     */
    @GET("auth/me")
    suspend fun meAuthMeGet(): Response<UserMe>

    /**
     * POST auth/register
     * Register
     * Zakłada konto i od razu loguje (zwraca token sesji).
     * Responses:
     *  - 201: Successful Response
     *  - 409: Email or display name already taken
     *  - 422: Validation Error
     *
     * @param registerIn 
     * @return [AuthOut]
     */
    @POST("auth/register")
    suspend fun registerAuthRegisterPost(@Body registerIn: RegisterIn): Response<AuthOut>

}
