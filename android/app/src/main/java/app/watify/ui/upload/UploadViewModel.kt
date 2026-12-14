package app.watify.ui.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.recordings.Visibility
import app.watify.data.upload.PickedFile
import app.watify.data.upload.UploadRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UploadUiState(
    val title: String = "",
    val file: PickedFile? = null,
    val fileError: String? = null,
    val titleError: String? = null,
    /** Błąd z API. */
    val error: String? = null,
    val isSending: Boolean = false,
    /** display_name zalogowanego. */
    val authorName: String? = null,
    /** Etap 5 (UV). */
    val visibility: Visibility = Visibility.Public,
) {
    val canSubmit: Boolean
        get() = !isSending && file != null && fileError == null && title.isNotBlank()
}

sealed interface UploadEffect {
    data object RequireLogin : UploadEffect
    data class Uploaded(val recordingId: String) : UploadEffect
}

/** Wgrywanie — UP w docs/mobile-spec.md. */
class UploadViewModel(
    private val upload: UploadRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(UploadUiState())
    val uiState: StateFlow<UploadUiState> = _uiState.asStateFlow()

    private val _effects = Channel<UploadEffect>(Channel.BUFFERED)
    val effects: Flow<UploadEffect> = _effects.receiveAsFlow()

    init {
        // StateFlow nie powtarza równych wartości, więc każde Guest to nowe przejście (UP1, UP3).
        viewModelScope.launch {
            account.session.collect { session ->
                when (session) {
                    SessionState.Loading -> Unit
                    SessionState.Guest -> _effects.send(UploadEffect.RequireLogin)
                    is SessionState.LoggedIn -> _uiState.update { it.copy(authorName = session.user.displayName) }
                }
            }
        }
    }

    fun onTitleChange(title: String) {
        _uiState.update { it.copy(title = title, titleError = null, error = null) }
    }

    fun onVisibilityChange(v: Visibility) {
        if (_uiState.value.isSending) return // UV5
        _uiState.update { it.copy(visibility = v, error = null) } // UV2
    }

    fun onFileSelected(file: PickedFile?) {
        if (file == null) return // UP18: anulowany wybór
        _uiState.update {
            it.copy(
                file = file,
                fileError = UploadValidation.validateFile(file.name, file.sizeBytes),
                error = null,
                // UP8: podpowiedź tytułu tylko, gdy użytkownik go jeszcze nie wpisał.
                title = if (it.title.isBlank()) UploadValidation.titleFromFileName(file.name) else it.title,
            )
        }
    }

    fun submit() {
        val state = _uiState.value
        if (state.isSending) return // UP15
        val file = state.file
        val fileError = if (file == null) {
            UploadValidation.FILE_REQUIRED
        } else {
            UploadValidation.validateFile(file.name, file.sizeBytes)
        }
        val titleError = UploadValidation.validateTitle(state.title)
        if (file == null || fileError != null || titleError != null) {
            _uiState.update { it.copy(fileError = fileError, titleError = titleError) }
            return
        }
        val title = state.title.trim()
        _uiState.update { it.copy(isSending = true, error = null, titleError = null) }
        viewModelScope.launch {
            when (val result = upload.upload(title, file, state.visibility)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSending = false) }
                    _effects.send(UploadEffect.Uploaded(result.value.id))
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSending = false, error = translator.translate(result.failure))
                }
            }
        }
    }
}
