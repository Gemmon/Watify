package app.watify.ui.recording

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingsRepository
import app.watify.data.recordings.Visibility
import app.watify.ui.common.canDeleteRecording
import app.watify.ui.common.canEditRecording
import app.watify.ui.upload.UploadValidation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RecordingManageUiState(
    /** Ostatnie dane z onRecording / z odpowiedzi PATCH. */
    val recording: Recording? = null,
    val canEdit: Boolean = false,
    val canDelete: Boolean = false,
    val isEditing: Boolean = false,
    val titleDraft: String = "",
    val visibilityDraft: Visibility = Visibility.Public,
    /** Walidacja lokalna (UploadValidation.validateTitle). */
    val titleError: String? = null,
    /** Błąd z API przy zapisie. */
    val saveError: String? = null,
    val isSaving: Boolean = false,
    /** Okno potwierdzenia usunięcia otwarte. */
    val confirmDelete: Boolean = false,
    val isDeleting: Boolean = false,
    val deleteError: String? = null,
)

sealed interface RecordingManageEffect {
    data class Updated(val recording: Recording) : RecordingManageEffect

    /** [byOwner] = usuwający jest właścicielem (inaczej administrator). */
    data class Deleted(val title: String, val ownerId: String, val byOwner: Boolean) : RecordingManageEffect
}

/** Edycja i usuwanie nagrania — ED i DL w docs/mobile-spec.md. */
class RecordingManageViewModel(
    private val recordingId: String,
    private val recordings: RecordingsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(RecordingManageUiState())
    val uiState: StateFlow<RecordingManageUiState> = _uiState.asStateFlow()

    private val _effects = Channel<RecordingManageEffect>(Channel.BUFFERED)
    val effects: Flow<RecordingManageEffect> = _effects.receiveAsFlow()

    init {
        // ED4, ED5: uprawnienia przeliczane przy każdej zmianie sesji.
        viewModelScope.launch {
            account.session.collect { session -> _uiState.update { it.withPermissions(session) } }
        }
    }

    /** Ekran woła przy każdej zmianie obiektu nagrania; szkice edycji zostają (ED14). */
    fun onRecording(recording: Recording) {
        _uiState.update { it.copy(recording = recording).withPermissions(account.session.value) }
    }

    fun startEdit() {
        val s = _uiState.value
        val recording = s.recording ?: return
        if (!s.canEdit || s.isEditing || s.isDeleting) return // ED6, DL9
        _uiState.update {
            it.copy(
                isEditing = true,
                titleDraft = recording.title,
                visibilityDraft = recording.visibility,
                titleError = null,
                saveError = null,
            )
        }
    }

    fun cancelEdit() {
        _uiState.update { it.copy(isEditing = false, titleError = null, saveError = null) } // ED7
    }

    fun onTitleChange(text: String) {
        _uiState.update { it.copy(titleDraft = text, titleError = null, saveError = null) } // ED8
    }

    fun onVisibilityChange(v: Visibility) {
        _uiState.update { it.copy(visibilityDraft = v, titleError = null, saveError = null) } // ED8
    }

    fun save() {
        val s = _uiState.value
        if (!s.isEditing || s.isSaving || s.isDeleting) return // ED13, DL9
        val recording = s.recording ?: return
        val titleError = UploadValidation.validateTitle(s.titleDraft)
        if (titleError != null) {
            _uiState.update { it.copy(titleError = titleError) } // ED9
            return
        }
        val title = s.titleDraft.trim()
        val visibility = s.visibilityDraft
        if (title == recording.title && visibility == recording.visibility) {
            _uiState.update { it.copy(isEditing = false, titleError = null, saveError = null) } // ED10
            return
        }
        _uiState.update { it.copy(isSaving = true, titleError = null, saveError = null) }
        viewModelScope.launch {
            // ED11: zawsze oba pola.
            when (val result = recordings.update(recordingId, title, visibility)) {
                is ApiResult.Success -> {
                    val updated = result.value
                    _uiState.update {
                        it.copy(recording = updated, isEditing = false, isSaving = false)
                            .withPermissions(account.session.value)
                    }
                    _effects.trySend(RecordingManageEffect.Updated(updated))
                }
                // ED12: szkice zachowane, formularz otwarty.
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSaving = false, saveError = translator.translate(result.failure))
                }
            }
        }
    }

    fun requestDelete() {
        val s = _uiState.value
        if (!s.canDelete || s.isDeleting) return // DL2, DL8
        _uiState.update { it.copy(confirmDelete = true, deleteError = null) } // DL1
    }

    fun cancelDelete() {
        _uiState.update { it.copy(confirmDelete = false) } // DL3
    }

    fun confirmDelete() {
        val s = _uiState.value
        if (!s.confirmDelete || s.isDeleting) return // DL8
        val recording = s.recording ?: return
        val viewerId = (account.session.value as? SessionState.LoggedIn)?.user?.id
        val byOwner = viewerId != null && viewerId == recording.ownerId
        _uiState.update { it.copy(confirmDelete = false, isDeleting = true, deleteError = null) }
        viewModelScope.launch {
            val result = recordings.delete(recordingId)
            val gone = result is ApiResult.Success ||
                (result is ApiResult.Failure && (result.failure as? ApiFailure.Http)?.status == 404) // DL6
            if (gone) {
                // DL4, DL5: isDeleting zostaje true — ekran zaraz znika.
                _effects.trySend(RecordingManageEffect.Deleted(recording.title, recording.ownerId, byOwner))
            } else {
                val failure = (result as ApiResult.Failure).failure
                _uiState.update { it.copy(isDeleting = false, deleteError = translator.translate(failure)) } // DL7
            }
        }
    }

    /** ED1–ED5: uprawnienia dla bieżącej sesji; utrata uprawnienia zamyka edycję / potwierdzenie. */
    private fun RecordingManageUiState.withPermissions(session: SessionState): RecordingManageUiState {
        val viewer = (session as? SessionState.LoggedIn)?.user
        val rec = recording
        val edit = rec != null && viewer != null && canEditRecording(viewer, rec)
        val delete = rec != null && viewer != null && canDeleteRecording(viewer, rec)
        return copy(
            canEdit = edit,
            canDelete = delete,
            isEditing = isEditing && edit,
            titleError = if (edit) titleError else null,
            saveError = if (edit) saveError else null,
            confirmDelete = confirmDelete && delete,
        )
    }
}
