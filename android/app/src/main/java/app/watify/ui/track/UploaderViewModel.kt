package app.watify.ui.track

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.safety.SafetyRepository
import app.watify.data.users.UserProfile
import app.watify.data.users.UsersRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UploaderUiState(
    /** Null until it is read; following waits for it. */
    val profile: UserProfile? = null,
    /** Following, unfollowing or blocking is on its way. */
    val isBusy: Boolean = false,
    /** Why the last of them failed. */
    val error: String? = null,
    val confirmBlock: Boolean = false,
)

sealed interface UploaderEffect {
    /** The uploader is blocked: their track goes away, so the screen closes. */
    data object Blocked : UploaderEffect
}

/** Follow and block the uploader of the track on screen, from the player's menu. */
class UploaderViewModel(
    private val ownerId: String,
    private val users: UsersRepository,
    private val safety: SafetyRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(UploaderUiState())
    val uiState: StateFlow<UploaderUiState> = _uiState.asStateFlow()

    private val _effects = Channel<UploaderEffect>(Channel.BUFFERED)
    val effects: Flow<UploaderEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            val result = users.profile(ownerId)
            if (result is ApiResult.Success) _uiState.update { it.copy(profile = result.value) }
        }
    }

    fun toggleFollow() {
        val s = _uiState.value
        val profile = s.profile ?: return
        if (s.isBusy) return
        val follow = !profile.followedByMe
        _uiState.update { it.copy(isBusy = true, error = null) }
        viewModelScope.launch {
            val result = users.setFollowed(ownerId, follow)
            _uiState.update { state ->
                when (result) {
                    is ApiResult.Success -> state.copy(isBusy = false, profile = state.profile?.withFollow(follow))
                    is ApiResult.Failure -> state.copy(isBusy = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun UserProfile.withFollow(follow: Boolean): UserProfile =
        if (follow == followedByMe) this
        else copy(followedByMe = follow, followers = (followers + if (follow) 1 else -1).coerceAtLeast(0))

    fun requestBlock() = _uiState.update { it.copy(confirmBlock = true, error = null) }

    fun cancelBlock() = _uiState.update { it.copy(confirmBlock = false) }

    fun confirmBlock() {
        val s = _uiState.value
        if (!s.confirmBlock || s.isBusy) return
        _uiState.update { it.copy(confirmBlock = false, isBusy = true) }
        viewModelScope.launch {
            when (val result = safety.block(ownerId)) {
                // Stays busy: the screen is about to go away.
                is ApiResult.Success -> _effects.trySend(UploaderEffect.Blocked)
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isBusy = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    fun dismissError() = _uiState.update { it.copy(error = null) }
}
