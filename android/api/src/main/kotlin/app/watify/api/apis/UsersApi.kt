package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.Accepted
import app.watify.api.models.AccountDeletionInfo
import app.watify.api.models.AvatarRequest
import app.watify.api.models.AvatarUpload
import app.watify.api.models.DataExport
import app.watify.api.models.DeleteAccountRequest
import app.watify.api.models.DeletionScheduled
import app.watify.api.models.EmailChangeRequest
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.Me
import app.watify.api.models.PasswordChangeRequest
import app.watify.api.models.Problem
import app.watify.api.models.ProfileChanges
import app.watify.api.models.Tokens

interface UsersApi {
    /**
     * POST me/email
     * Ask to change your email address; a confirmation link goes to the new one
     * Needs your password. The account keeps its old address until the link is used (&#x60;POST /auth/email/confirm&#x60;). Answers 202 whether or not the new address is free. 403 &#x60;wrong-password&#x60;, or &#x60;password-required&#x60; for an account without a password.
     * Responses:
     *  - 202: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *
     * @param emailChangeRequest 
     * @return [Accepted]
     */
    @POST("me/email")
    suspend fun changeEmail(@Body emailChangeRequest: EmailChangeRequest): Response<Accepted>

    /**
     * POST me/password
     * Change your password; every other sign-in ends
     * Needs the current password. Revokes all refresh tokens and returns new tokens for this client, as &#x60;POST /auth/login&#x60; does.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 422: Unprocessable Content
     *  - 429: Too Many Requests
     *  - 503: Service Unavailable
     *
     * @param passwordChangeRequest 
     * @return [Tokens]
     */
    @POST("me/password")
    suspend fun changePassword(@Body passwordChangeRequest: PasswordChangeRequest): Response<Tokens>

    /**
     * DELETE me
     * Delete your account and all your content
     * Needs your password. The account is closed at once (no sign-in, every token revoked, hidden from everyone) and the job &#x60;accounts.delete_account&#x60; then removes the data and the stored files for good. Deleting again changes nothing. 403 &#x60;wrong-password&#x60;, or &#x60;password-required&#x60; for an account without a password: set one through &#39;forgot password&#39; first. Banned accounts can delete too. The last active administrator must promote a replacement before deleting their account.
     * Responses:
     *  - 202: Successful Response
     *  - 401: Unauthorized
     *  - 403: Forbidden
     *  - 409: Conflict
     *  - 422: Validation Error
     *  - 429: Too Many Requests
     *
     * @param deleteAccountRequest 
     * @return [DeletionScheduled]
     */
    @HTTP(method = "DELETE", path = "me", hasBody = true)
    suspend fun deleteMe(@Body deleteAccountRequest: DeleteAccountRequest): Response<DeletionScheduled>

    /**
     * GET me/export
     * Download your personal data as JSON
     * Your profile, accepted terms, track metadata, likes, playlists, follows, followers (ids only), blocks, comments, onboarding genres and reports. Not included: audio files and listening events (ADR 0059).
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 429: Too Many Requests
     *
     * @return [DataExport]
     */
    @GET("me/export")
    suspend fun exportMe(): Response<DataExport>

    /**
     * GET account-deletion
     * What account deletion does (public; the page Google Play asks for)
     * Static text for the public deletion page and the in-app screen: what is deleted, what is kept and for how long, and the steps. Deleting itself is &#x60;DELETE /me&#x60; after signing in.
     * Responses:
     *  - 200: Successful Response
     *
     * @return [AccountDeletionInfo]
     */
    @GET("account-deletion")
    suspend fun getAccountDeletionInfo(): Response<AccountDeletionInfo>

    /**
     * GET me
     * Your own profile
     * 
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *
     * @return [Me]
     */
    @GET("me")
    suspend fun getMe(): Response<Me>

    /**
     * POST me/avatar
     * Get a presigned URL to upload a new avatar
     * PUT the image (JPEG, PNG or WebP, at most 5 MB) to &#x60;upload.url&#x60; with the given headers, then send &#x60;avatar_id&#x60; in &#x60;PATCH /me&#x60;. Nothing changes until then.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 422: Unprocessable Content
     *
     * @param avatarRequest 
     * @return [AvatarUpload]
     */
    @POST("me/avatar")
    suspend fun startAvatarUpload(@Body avatarRequest: AvatarRequest): Response<AvatarUpload>

    /**
     * PATCH me
     * Change your display name, bio, avatar or account language
     * Send only what changes. To change the avatar, &#x60;POST /me/avatar&#x60;, PUT the image to the returned URL, then send the &#x60;avatar_id&#x60; here; &#x60;null&#x60; removes it. 422 for a word the filter refuses (D-054) or an avatar that is not a JPEG, PNG or WebP of at most 5 MB; 409 &#x60;avatar-not-uploaded&#x60; while the image is missing.
     * Responses:
     *  - 200: Successful Response
     *  - 401: Unauthorized
     *  - 409: Conflict
     *  - 422: Unprocessable Content
     *
     * @param profileChanges 
     * @return [Me]
     */
    @PATCH("me")
    suspend fun updateMe(@Body profileChanges: ProfileChanges): Response<Me>

}
