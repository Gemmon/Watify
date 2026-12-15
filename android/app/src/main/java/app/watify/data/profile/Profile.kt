package app.watify.data.profile

import androidx.compose.runtime.remember
import app.watify.api.models.AvatarRequest
import app.watify.api.models.DeleteAccountRequest
import app.watify.api.models.EmailChangeRequest
import app.watify.api.models.Me
import app.watify.api.models.PasswordChangeRequest
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.Network
import app.watify.core.network.TokenRefresher
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.core.network.orJsonNull
import app.watify.core.session.SessionStore
import app.watify.core.session.Tokens
import app.watify.data.account.AccountRepository
import app.watify.data.upload.PresignedPut
import app.watify.data.upload.StoragePut
import app.watify.data.upload.UploadContent
import app.watify.data.upload.put
import app.watify.data.users.CachedUserNames
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class OwnProfile(
    val id: String,
    val email: String,
    val displayName: String,
    val bio: String?,
    val avatarUrl: String?,
    val hasPassword: Boolean,
    val uploadBanned: Boolean,
)

const val MAX_AVATAR_BYTES = 5L * 1024 * 1024

/** The signed-in user's own account: S13, C5 and C6 in docs/mobile/android-contract.md. */
interface ProfileRepository {
    suspend fun get(): ApiResult<OwnProfile>

    /** Sends only what differs from [from]; an empty [bio] clears it. */
    suspend fun update(from: OwnProfile, displayName: String, bio: String): ApiResult<OwnProfile>
    suspend fun setAvatar(image: UploadContent): ApiResult<OwnProfile>
    suspend fun clearAvatar(): ApiResult<OwnProfile>

    /** A link goes to the new address; the old one stays until it is opened. */
    suspend fun requestEmailChange(newEmail: String, password: String): ApiResult<Unit>
    suspend fun changePassword(current: String, new: String): ApiResult<Unit>
    suspend fun export(to: OutputStream): ApiResult<Unit>

    /** Closes the account and ends the session. */
    suspend fun deleteAccount(password: String): ApiResult<Unit>
}

class DefaultProfileRepository(
    private val api: WatifyApi,
    private val store: SessionStore,
    private val refresher: TokenRefresher,
    private val account: AccountRepository,
    private val names: CachedUserNames,
    private val storage: StoragePut,
) : ProfileRepository {
    override suspend fun get(): ApiResult<OwnProfile> = apiCall { api.users.getMe() }.map { it.toDomain() }

    override suspend fun update(from: OwnProfile, displayName: String, bio: String): ApiResult<OwnProfile> {
        val changes = buildMap<String, JsonElement> {
            if (displayName != from.displayName) put("display_name", JsonPrimitive(displayName))
            val newBio = bio.ifBlank { null }
            if (newBio != from.bio) put("bio", newBio.orJsonNull())
        }
        return if (changes.isEmpty()) ApiResult.Success(from) else patch(changes)
    }

    override suspend fun setAvatar(image: UploadContent): ApiResult<OwnProfile> {
        val type = AvatarRequest.ContentType.entries.firstOrNull { it.value == image.contentType }
            ?: return ApiResult.Failure(ApiFailure.Unexpected("avatar type ${image.contentType}"))
        val target = when (val result = apiCall { api.users.startAvatarUpload(AvatarRequest(type)) }) {
            is ApiResult.Failure -> return result
            is ApiResult.Success -> result.value
        }
        val put = storage.put(PresignedPut(target.upload.url, target.upload.headers), image)
        if (put is ApiResult.Failure) return put
        return patch(mapOf("avatar_id" to JsonPrimitive(target.avatarId)))
    }

    override suspend fun clearAvatar(): ApiResult<OwnProfile> = patch(mapOf("avatar_id" to JsonNull))

    private suspend fun patch(changes: Map<String, JsonElement>): ApiResult<OwnProfile> {
        val result = apiCall { api.nullable.patchMe(JsonObject(changes)) }.map { it.toDomain() }
        if (result is ApiResult.Success) {
            names.remember(result.value.id, result.value.displayName)
            account.refreshUser()
        }
        return result
    }

    override suspend fun requestEmailChange(newEmail: String, password: String): ApiResult<Unit> =
        apiCall { api.users.changeEmail(EmailChangeRequest(newEmail = newEmail, password = password)) }.map { }

    /** Every other sign-in ends, this one gets a new pair; no refresh may run in between (S13). */
    override suspend fun changePassword(current: String, new: String): ApiResult<Unit> {
        // Makes sure the access token is fresh first: inside `withoutRefresh` a 401 could not recover.
        account.refreshUser()
        val before = store.session.value ?: return ApiResult.Failure(ApiFailure.Http(401, null))
        val result = apiCall {
            api.users.changePassword(PasswordChangeRequest(currentPassword = current, newPassword = new))
        }
        if (result is ApiResult.Success) {
            refresher.withoutRefresh {
                val old = store.session.value?.tokens ?: before.tokens
                store.replaceTokens(
                    old.refresh,
                    Tokens(result.value.accessToken, result.value.refreshToken ?: old.refresh),
                )
            }
        }
        return result.map { }
    }

    override suspend fun export(to: OutputStream): ApiResult<Unit> =
        when (val result = apiCall { api.nullable.exportMe() }) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> withContext(Dispatchers.IO) {
                try {
                    result.value.use { body -> body.byteStream().copyTo(to) }
                    ApiResult.Success(Unit)
                } catch (_: IOException) {
                    ApiResult.Failure(ApiFailure.Network)
                }
            }
        }

    override suspend fun deleteAccount(password: String): ApiResult<Unit> {
        val result = apiCall { api.users.deleteMe(DeleteAccountRequest(password = password)) }
        if (result is ApiResult.Success) {
            // The tokens are dead already: without them logout sends nothing and waits until the guest state shows.
            store.clear()
            account.logout()
        }
        return result.map { }
    }
}

private fun Me.toDomain() = OwnProfile(
    id = id.toString(),
    email = email,
    displayName = displayName,
    bio = bio,
    avatarUrl = avatarUrl,
    hasPassword = hasPassword,
    uploadBanned = uploadBanned,
)
