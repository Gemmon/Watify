package app.watify.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.profile.MAX_AVATAR_BYTES
import app.watify.data.profile.OwnProfile
import app.watify.data.profile.ProfileRepository
import app.watify.data.upload.UploadContent
import app.watify.ui.account.AuthValidation
import app.watify.ui.common.codePointLength
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One form of the screen: what it is doing and how the last try ended. */
data class FormStatus(val isBusy: Boolean = false, val error: String? = null, val done: String? = null)

const val BIO_MAX = 500

data class SettingsUiState(
    val profile: OwnProfile? = null,
    /** Why the profile could not be read. */
    val error: String? = null,
    val displayName: String = "",
    val bio: String = "",
    val profileStatus: FormStatus = FormStatus(),
    val avatarStatus: FormStatus = FormStatus(),
    val newEmail: String = "",
    val emailPassword: String = "",
    val emailStatus: FormStatus = FormStatus(),
    val currentPassword: String = "",
    val newPassword: String = "",
    val passwordStatus: FormStatus = FormStatus(),
    val exportStatus: FormStatus = FormStatus(),
    val deletePassword: String = "",
    val confirmDelete: Boolean = false,
    val deleteStatus: FormStatus = FormStatus(),
)

/** The signed-in user's account: S13, C5 and C6 in docs/mobile/android-contract.md. */
class SettingsViewModel(
    private val repository: ProfileRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(error = null) }
        viewModelScope.launch {
            when (val result = repository.get()) {
                is ApiResult.Success -> _uiState.update { it.withProfile(result.value) }
                is ApiResult.Failure -> _uiState.update { it.copy(error = translator.translate(result.failure)) }
            }
        }
    }

    fun onDisplayNameChange(v: String) = _uiState.update { it.copy(displayName = v, profileStatus = FormStatus()) }
    fun onBioChange(v: String) = _uiState.update { it.copy(bio = v, profileStatus = FormStatus()) }
    fun onNewEmailChange(v: String) = _uiState.update { it.copy(newEmail = v, emailStatus = FormStatus()) }
    fun onEmailPasswordChange(v: String) = _uiState.update { it.copy(emailPassword = v, emailStatus = FormStatus()) }
    fun onCurrentPasswordChange(v: String) = _uiState.update { it.copy(currentPassword = v, passwordStatus = FormStatus()) }
    fun onNewPasswordChange(v: String) = _uiState.update { it.copy(newPassword = v, passwordStatus = FormStatus()) }
    fun onDeletePasswordChange(v: String) = _uiState.update { it.copy(deletePassword = v, deleteStatus = FormStatus()) }

    fun saveProfile() {
        val s = _uiState.value
        val profile = s.profile ?: return
        if (s.profileStatus.isBusy) return
        val problem = AuthValidation.validateDisplayName(s.displayName)
            ?: "A bio has at most $BIO_MAX characters.".takeIf { s.bio.trim().codePointLength() > BIO_MAX }
        if (problem != null) {
            _uiState.update { it.copy(profileStatus = FormStatus(error = problem)) }
            return
        }
        run(
            status = { state, status -> state.copy(profileStatus = status) },
            call = { repository.update(profile, s.displayName.trim(), s.bio.trim()) },
        ) { state, saved -> state.withProfile(saved).copy(profileStatus = FormStatus(done = "Profile saved.")) }
    }

    /** null: the picked file could not be read. */
    fun setAvatar(image: UploadContent?) {
        val problem = when {
            image == null -> "The image cannot be read."
            image.contentType !in IMAGE_TYPES -> "Choose a JPEG, PNG or WebP image."
            image.length > MAX_AVATAR_BYTES -> "The image is larger than 5 MB."
            else -> null
        }
        if (image == null || problem != null) {
            _uiState.update { it.copy(avatarStatus = FormStatus(error = problem)) }
            return
        }
        changeAvatar("Avatar saved.") { repository.setAvatar(image) }
    }

    fun clearAvatar() = changeAvatar("Avatar removed.") { repository.clearAvatar() }

    private fun changeAvatar(done: String, call: suspend () -> ApiResult<OwnProfile>) {
        if (_uiState.value.avatarStatus.isBusy) return
        run({ state, status -> state.copy(avatarStatus = status) }, call) { state, saved ->
            // Only the picture: the name and the bio may hold unsaved changes.
            state.copy(profile = saved, avatarStatus = FormStatus(done = done))
        }
    }

    fun changeEmail() {
        val s = _uiState.value
        if (s.emailStatus.isBusy) return
        val problem = AuthValidation.validateEmail(s.newEmail) ?: AuthValidation.validateLoginPassword(s.emailPassword)
        if (problem != null) {
            _uiState.update { it.copy(emailStatus = FormStatus(error = problem)) }
            return
        }
        run(
            status = { state, status -> state.copy(emailStatus = status) },
            call = { repository.requestEmailChange(s.newEmail.trim(), s.emailPassword) },
        ) { state, _ ->
            state.copy(
                emailPassword = "",
                emailStatus = FormStatus(
                    done = "If the address can be used, we sent a link to it. Your address changes when you open that link.",
                ),
            )
        }
    }

    fun changePassword() {
        val s = _uiState.value
        if (s.passwordStatus.isBusy) return
        val problem = AuthValidation.validateLoginPassword(s.currentPassword)
            ?: AuthValidation.validateNewPassword(s.newPassword)
        if (problem != null) {
            _uiState.update { it.copy(passwordStatus = FormStatus(error = problem)) }
            return
        }
        run(
            status = { state, status -> state.copy(passwordStatus = status) },
            call = { repository.changePassword(s.currentPassword, s.newPassword) },
        ) { state, _ ->
            state.copy(
                currentPassword = "",
                newPassword = "",
                passwordStatus = FormStatus(done = "Password changed. You were signed out of your other devices."),
            )
        }
    }

    fun export(open: () -> OutputStream?) {
        if (_uiState.value.exportStatus.isBusy) return
        run(
            status = { state, status -> state.copy(exportStatus = status) },
            call = {
                val target = withContext(Dispatchers.IO) { runCatching(open).getOrNull() }
                if (target == null) ApiResult.Failure(ApiFailure.Unexpected("export file")) else target.use { repository.export(it) }
            },
        ) { state, _ -> state.copy(exportStatus = FormStatus(done = "Your data is saved.")) }
    }

    fun requestDelete() {
        val problem = AuthValidation.validateLoginPassword(_uiState.value.deletePassword)
        _uiState.update {
            if (problem != null) it.copy(deleteStatus = FormStatus(error = problem)) else it.copy(confirmDelete = true)
        }
    }

    fun cancelDelete() = _uiState.update { it.copy(confirmDelete = false) }

    fun confirmDelete() {
        val s = _uiState.value
        if (!s.confirmDelete || s.deleteStatus.isBusy) return
        _uiState.update { it.copy(confirmDelete = false) }
        run(
            status = { state, status -> state.copy(deleteStatus = status) },
            call = { repository.deleteAccount(s.deletePassword) },
            // The session is over, which closes the screen.
        ) { state, _ -> state.copy(deletePassword = "") }
    }

    private fun <T> run(
        status: (SettingsUiState, FormStatus) -> SettingsUiState,
        call: suspend () -> ApiResult<T>,
        onSuccess: (SettingsUiState, T) -> SettingsUiState,
    ) {
        _uiState.update { status(it, FormStatus(isBusy = true)) }
        viewModelScope.launch {
            val result = call()
            _uiState.update {
                when (result) {
                    is ApiResult.Success -> onSuccess(it, result.value)
                    is ApiResult.Failure -> status(it, FormStatus(error = translator.translate(result.failure)))
                }
            }
        }
    }

    private fun SettingsUiState.withProfile(profile: OwnProfile) =
        copy(profile = profile, displayName = profile.displayName, bio = profile.bio.orEmpty())

    companion object {
        val IMAGE_TYPES = listOf("image/jpeg", "image/png", "image/webp")
    }
}
