package app.watify.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.recordings.Visibility
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.checkPlaylistDescription
import app.watify.ui.common.checkPlaylistName
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NewPlaylistUiState(
    val name: String = "",
    val description: String = "",
    val visibility: Visibility = Visibility.Public,
    val nameError: String? = null,
    val descriptionError: String? = null,
    /** Błąd z API. */
    val error: String? = null,
    val isSaving: Boolean = false,
)

sealed interface NewPlaylistEffect {
    data object RequireLogin : NewPlaylistEffect
    data class Created(val playlistId: String) : NewPlaylistEffect
}

/** Formularz „Nowa playlista” — NP w docs/mobile-spec.md. */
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
        // NP2: StateFlow emituje tylko zmiany, więc każde Guest to nowe przejście w Guest.
        viewModelScope.launch {
            account.session.collect { session ->
                if (session is SessionState.Guest) _effects.trySend(NewPlaylistEffect.RequireLogin)
            }
        }
    }

    fun onNameChange(text: String) {
        if (_uiState.value.isSaving) return // NP8
        _uiState.update { it.copy(name = text, nameError = null, error = null) }
    }

    fun onDescriptionChange(text: String) {
        if (_uiState.value.isSaving) return // NP8
        _uiState.update { it.copy(description = text, descriptionError = null, error = null) }
    }

    fun onVisibilityChange(v: Visibility) {
        if (_uiState.value.isSaving) return // NP8
        _uiState.update { it.copy(visibility = v, error = null) }
    }

    fun submit() {
        val s = _uiState.value
        if (s.isSaving) return // NP8
        when (account.session.value) {
            SessionState.Loading -> return // NP9
            SessionState.Guest -> {
                _effects.trySend(NewPlaylistEffect.RequireLogin) // NP9
                return
            }
            is SessionState.LoggedIn -> Unit
        }
        // NP4: oba pola sprawdzane naraz.
        val nameCheck = checkPlaylistName(s.name)
        val descriptionCheck = checkPlaylistDescription(s.description)
        if (nameCheck !is FieldCheck.Ok || descriptionCheck !is FieldCheck.Ok) {
            _uiState.update {
                it.copy(
                    nameError = (nameCheck as? FieldCheck.Invalid)?.message,
                    descriptionError = (descriptionCheck as? FieldCheck.Invalid)?.message,
                )
            }
            return
        }
        val name = nameCheck.value
        val description = descriptionCheck.value
        _uiState.update { it.copy(isSaving = true, error = null, nameError = null, descriptionError = null) }
        viewModelScope.launch {
            when (val result = playlists.create(name, description, s.visibility)) {
                // NP5: isSaving zostaje true — ekran zaraz znika.
                is ApiResult.Success -> _effects.trySend(NewPlaylistEffect.Created(result.value.id))
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSaving = false, error = translator.translate(result.failure)) // NP7
                }
            }
        }
    }
}
