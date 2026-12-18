package app.watify.ui.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.tracks.TracksRepository
import app.watify.data.tracks.Visibility
import app.watify.data.upload.CoverFinder
import app.watify.data.upload.PickedFile
import app.watify.data.upload.UploadForm
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class UploadUiState(
    val title: String = "",
    val audio: PickedFile? = null,
    /** The cover picked by hand; it wins over [foundCover]. */
    val cover: PickedFile? = null,
    /** The cover inside the audio file (D-093). */
    val foundCover: PickedFile? = null,
    /** The audio file is still being looked through for a cover. */
    val isFindingCover: Boolean = false,
    val description: String = "",
    val tags: String = "",
    val visibility: Visibility = Visibility.Public,
    /** On at first, as on the web (D-082). */
    val publishWhenReady: Boolean = true,
    val titleError: String? = null,
    val audioError: String? = null,
    val coverError: String? = null,
    val descriptionError: String? = null,
    val tagsError: String? = null,
    val uploads: List<UploadJob> = emptyList(),
    /** Uploads whose track is being published. */
    val publishing: Set<String> = emptySet(),
    /** Why publishing an upload failed, by its id. */
    val publishErrors: Map<String, String> = emptyMap(),
) {
    /** What the form shows and what is sent. */
    val shownCover: PickedFile? get() = cover ?: foundCover

    internal val hasErrors: Boolean
        get() = listOf(titleError, audioError, coverError, descriptionError, tagsError).any { it != null }
}

sealed interface UploadEffect {
    data object RequireLogin : UploadEffect

    /** Accept the terms, then call [UploadViewModel.submit] again, or retry [jobId]. */
    data class RequireTerms(val jobId: String?) : UploadEffect
    data class Published(val trackId: String) : UploadEffect
}

/** The upload form and the uploads made on this device: rules U in docs/mobile/android-contract.md. */
class UploadViewModel(
    private val repository: UploadsRepository,
    private val tracks: TracksRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val covers: CoverFinder,
) : ViewModel() {
    private var coverSearch: Job? = null

    private val _uiState = MutableStateFlow(UploadUiState())
    val uiState: StateFlow<UploadUiState> = _uiState.asStateFlow()

    private val _effects = Channel<UploadEffect>(Channel.BUFFERED)
    val effects: Flow<UploadEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            account.session.collect { if (it is SessionState.Guest) _effects.trySend(UploadEffect.RequireLogin) }
        }
        viewModelScope.launch {
            repository.uploads.collect { uploads -> _uiState.update { it.copy(uploads = uploads) } }
        }
    }

    fun onTitleChange(v: String) = _uiState.update { it.copy(title = v, titleError = null) }
    fun onDescriptionChange(v: String) = _uiState.update { it.copy(description = v, descriptionError = null) }
    fun onTagsChange(v: String) = _uiState.update { it.copy(tags = v, tagsError = null) }
    fun onVisibilityChange(v: Visibility) = _uiState.update { it.copy(visibility = v) }
    fun onPublishWhenReadyChange(v: Boolean) = _uiState.update { it.copy(publishWhenReady = v) }

    /** null: the picked file cannot be read. The title is suggested only while it is empty. */
    fun onAudioPicked(file: PickedFile?) {
        if (file == null) {
            _uiState.update { it.copy(audioError = translator.string(R.string.upload_file_unreadable)) }
            return
        }
        val error = UploadValidation.validateAudio(file)?.resolve(translator)
        _uiState.update {
            it.copy(
                audio = file,
                audioError = error,
                title = it.title.ifBlank { UploadValidation.titleFromFileName(file.name) },
                titleError = null,
                foundCover = null,
                isFindingCover = error == null,
            )
        }
        coverSearch?.cancel()
        if (error == null) coverSearch = viewModelScope.launch { findCover(file) }
    }

    /** A file from a cloud can take long to read: after a while the form goes on without its cover. */
    private suspend fun findCover(audio: PickedFile) {
        val search = viewModelScope.async { covers.find(audio) }
        try {
            val found = withTimeoutOrNull(COVER_SEARCH_MS) { search.await() }
            _uiState.update { it.copy(foundCover = found, isFindingCover = false) }
        } finally {
            search.cancel()
        }
    }

    fun onCoverPicked(file: PickedFile?) = _uiState.update {
        if (file == null) it.copy(coverError = translator.string(R.string.upload_file_unreadable))
        else it.copy(cover = file, coverError = UploadValidation.validateCover(file)?.resolve(translator))
    }

    /** Without the picked cover the one found in the file is back; removing that leaves none. */
    fun onCoverRemoved() = _uiState.update {
        if (it.cover != null) it.copy(cover = null, coverError = null) else it.copy(foundCover = null)
    }

    fun submit() {
        val user = (account.session.value as? SessionState.LoggedIn)?.user ?: return
        val s = _uiState.value
        // What the form shows is what is sent, so it waits until the cover is there or is not.
        if (s.isFindingCover) return
        val checked = s.copy(
            titleError = UploadValidation.validateTitle(s.title)?.resolve(translator),
            audioError = UploadValidation.validateAudio(s.audio)?.resolve(translator),
            coverError = UploadValidation.validateCover(s.cover)?.resolve(translator),
            descriptionError = UploadValidation.validateDescription(s.description)?.resolve(translator),
            tagsError = UploadValidation.validateTags(s.tags)?.resolve(translator),
        )
        _uiState.value = checked
        val audio = s.audio
        if (checked.hasErrors || audio == null) return
        if (!user.termsAccepted) {
            _effects.trySend(UploadEffect.RequireTerms(jobId = null))
            return
        }
        val form = UploadForm(
            title = s.title.trim(),
            audio = audio,
            cover = s.shownCover,
            description = s.description.trim().ifEmpty { null },
            tags = UploadValidation.parseTags(s.tags),
            visibility = s.visibility,
            publishWhenReady = s.publishWhenReady,
        )
        // Empty at once, so a second tap does not send the same file again.
        _uiState.update { UploadUiState(uploads = it.uploads, publishing = it.publishing, publishErrors = it.publishErrors) }
        viewModelScope.launch { repository.start(form) }
    }

    fun onAcceptTerms(jobId: String) {
        _effects.trySend(UploadEffect.RequireTerms(jobId))
    }

    fun retry(jobId: String) {
        viewModelScope.launch { repository.retry(jobId) }
    }

    fun dismiss(jobId: String) {
        viewModelScope.launch { repository.dismiss(jobId) }
    }

    /** U9. */
    fun publish(job: UploadJob) {
        val trackId = job.trackId ?: return
        if (job.id in _uiState.value.publishing) return
        _uiState.update { it.copy(publishing = it.publishing + job.id, publishErrors = it.publishErrors - job.id) }
        viewModelScope.launch {
            when (val result = tracks.publish(trackId)) {
                is ApiResult.Success -> {
                    repository.onPublished(trackId)
                    _effects.trySend(UploadEffect.Published(trackId))
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(publishErrors = it.publishErrors + (job.id to translator.translate(result.failure)))
                }
            }
            _uiState.update { it.copy(publishing = it.publishing - job.id) }
        }
    }

    companion object {
        const val COVER_SEARCH_MS = 10_000L
    }
}
