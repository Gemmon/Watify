package app.watify.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.error.problemType
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.playlists.PlaylistVisibility
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.checkPlaylistTitle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NewPlaylistUiState(
    val title: String = "",
    val visibility: PlaylistVisibility = PlaylistVisibility.Public,
    val titleError: String? = null,
    val error: String? = null,
    val isSaving: Boolean = false,
)

sealed interface NewPlaylistEffect {
    data object RequireLogin : NewPlaylistEffect

    /** The terms changed: creating waits until the user accepts them. */
    data object RequireTerms : NewPlaylistEffect
    data class Created(val playlistId: String) : NewPlaylistEffect
}

class NewPlaylistViewModel(
    private val playlists: PlaylistsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(NewPlaylistUiState())
    val uiState: StateFlow<NewPlaylistUiState> = _uiState.asStateFlow()

    private val _effects = Channel<NewPlaylistEffect>(Channel.BUFFERED)
    val effects: Flow<NewPlaylistEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            account.session.collect { if (it is SessionState.Guest) _effects.trySend(NewPlaylistEffect.RequireLogin) }
        }
    }

    fun onTitleChange(text: String) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(title = text, titleError = null, error = null) }
    }

    fun onVisibilityChange(v: PlaylistVisibility) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(visibility = v, error = null) }
    }

    fun submit() {
        val s = _uiState.value
        if (s.isSaving) return
        when (account.session.value) {
            SessionState.Loading -> return
            SessionState.Guest -> {
                _effects.trySend(NewPlaylistEffect.RequireLogin)
                return
            }
            is SessionState.LoggedIn -> Unit
        }
        val title = when (val check = checkPlaylistTitle(s.title)) {
            is FieldCheck.Invalid -> {
                _uiState.update { it.copy(titleError = check.message.resolve(translator)) }
                return
            }
            is FieldCheck.Ok -> check.value
        }
        _uiState.update { it.copy(isSaving = true, error = null, titleError = null) }
        viewModelScope.launch {
            when (val result = playlists.create(title, s.visibility)) {
                // Stays "saving": the screen is about to go away.
                is ApiResult.Success -> _effects.trySend(NewPlaylistEffect.Created(result.value.id))
                is ApiResult.Failure -> {
                    _uiState.update { it.copy(isSaving = false, error = translator.translate(result.failure)) }
                    if (result.failure.problemType() == "terms-not-accepted") {
                        _effects.trySend(NewPlaylistEffect.RequireTerms)
                    }
                }
            }
        }
    }
}
