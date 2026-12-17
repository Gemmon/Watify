package app.watify.ui.track

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackDetails
import app.watify.data.tracks.TrackEditingRepository
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.TracksRepository
import app.watify.data.tracks.Visibility
import app.watify.data.upload.UploadContent
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrackEditUiState(
    val track: Track? = null,
    val isOpen: Boolean = false,
    val title: String = "",
    val description: String = "",
    /** Comma-separated, as typed. */
    val tags: String = "",
    val visibility: Visibility = Visibility.Public,
    val titleError: String? = null,
    val isBusy: Boolean = false,
    val error: String? = null,
    val confirmDelete: Boolean = false,
) {
    val canEdit: Boolean get() = track != null && track.status != TrackStatus.Rejected && track.status != TrackStatus.Removed
    val canChangeCover: Boolean get() = track?.status in COVER_STATES
    val canDelete: Boolean get() = track?.status in COVER_STATES || track?.status == TrackStatus.Failed
    val isCoverProcessing: Boolean get() = track?.isCoverProcessing == true

    private companion object {
        val COVER_STATES = setOf(TrackStatus.Ready, TrackStatus.Published, TrackStatus.HeldForReview)
    }
}

sealed interface TrackEditEffect {
    /** The track is gone: the screen closes. */
    data object Deleted : TrackEditEffect
}

/** The owner edits the details and the cover of a track, or deletes it (D-075, D-088). The audio stays. */
class TrackEditViewModel(
    private val editing: TrackEditingRepository,
    private val tracks: TracksRepository,
    private val translator: ErrorTranslator,
    /** How long to wait between looks at a cover being resized. */
    private val coverPollMillis: Long = 2_000,
    private val onChanged: (Track) -> Unit,
) : ViewModel() {
    private val _uiState = MutableStateFlow(TrackEditUiState())
    val uiState: StateFlow<TrackEditUiState> = _uiState.asStateFlow()

    private val _effects = Channel<TrackEditEffect>(Channel.BUFFERED)
    val effects: Flow<TrackEditEffect> = _effects.receiveAsFlow()

    private var coverWatch: Job? = null

    fun onTrack(track: Track) = _uiState.update { it.copy(track = track) }

    fun open() {
        val track = _uiState.value.track ?: return
        _uiState.update {
            it.copy(
                isOpen = true,
                title = track.title,
                description = track.description.orEmpty(),
                tags = track.tags.joinToString(", "),
                visibility = track.visibility,
                titleError = null,
                error = null,
            )
        }
    }

    fun close() = _uiState.update { it.copy(isOpen = false, confirmDelete = false) }

    fun onTitleChange(text: String) = _uiState.update { it.copy(title = text, titleError = null, error = null) }
    fun onDescriptionChange(text: String) = _uiState.update { it.copy(description = text, error = null) }
    fun onTagsChange(text: String) = _uiState.update { it.copy(tags = text, error = null) }
    fun onVisibilityChange(visibility: Visibility) = _uiState.update { it.copy(visibility = visibility, error = null) }

    fun save() {
        val s = _uiState.value
        val track = s.track ?: return
        if (s.isBusy) return
        val title = s.title.trim()
        if (title.isEmpty()) {
            _uiState.update { it.copy(titleError = "Enter a title.") }
            return
        }
        val details = TrackDetails(
            title = title,
            description = s.description.trim().ifEmpty { null },
            tags = s.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            visibility = s.visibility,
        )
        run(closeOnSuccess = true) { editing.updateDetails(track.id, details) }
    }

    /** A new cover from the picker; null when the file could not be read. */
    fun setCover(image: UploadContent?) {
        val track = _uiState.value.track ?: return
        if (image == null) {
            _uiState.update { it.copy(error = "That file could not be read.") }
            return
        }
        if (image.contentType !in COVER_TYPES) {
            _uiState.update { it.copy(error = "Pick a JPEG, PNG or WebP image.") }
            return
        }
        if (image.length > MAX_COVER_BYTES) {
            _uiState.update { it.copy(error = "The image is larger than 10 MB.") }
            return
        }
        run(closeOnSuccess = false) { editing.replaceCover(track.id, image) }
    }

    fun removeCover() {
        val track = _uiState.value.track ?: return
        run(closeOnSuccess = false) {
            when (val removed = editing.removeCover(track.id)) {
                is ApiResult.Failure -> removed
                is ApiResult.Success -> tracks.get(track.id)
            }
        }
    }

    fun requestDelete() = _uiState.update { it.copy(confirmDelete = true, error = null) }

    fun cancelDelete() = _uiState.update { it.copy(confirmDelete = false) }

    fun dismissError() = _uiState.update { it.copy(error = null) }

    fun confirmDelete() {
        val s = _uiState.value
        val track = s.track ?: return
        if (!s.confirmDelete || s.isBusy) return
        _uiState.update { it.copy(confirmDelete = false, isBusy = true, error = null) }
        viewModelScope.launch {
            when (val result = editing.delete(track.id)) {
                // Stays busy: the screen is about to go away.
                is ApiResult.Success -> _effects.trySend(TrackEditEffect.Deleted)
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isBusy = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun run(closeOnSuccess: Boolean, action: suspend () -> ApiResult<Track>) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true, error = null) }
        viewModelScope.launch {
            when (val result = action()) {
                is ApiResult.Success -> {
                    changed(result.value)
                    _uiState.update { it.copy(isBusy = false, isOpen = it.isOpen && !closeOnSuccess) }
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isBusy = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun changed(track: Track) {
        _uiState.update { it.copy(track = track) }
        onChanged(track)
        if (track.isCoverProcessing) watchCover(track.id)
    }

    /** Looks at the track until the worker has resized the new cover. */
    private fun watchCover(id: String) {
        coverWatch?.cancel()
        coverWatch = viewModelScope.launch {
            repeat(MAX_COVER_LOOKS) {
                delay(coverPollMillis)
                val result = tracks.get(id)
                if (result is ApiResult.Success) {
                    _uiState.update { it.copy(track = result.value) }
                    onChanged(result.value)
                    if (!result.value.isCoverProcessing) return@launch
                }
            }
        }
    }

    private companion object {
        val COVER_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        const val MAX_COVER_BYTES = 10L * 1024 * 1024
        const val MAX_COVER_LOOKS = 30
    }
}
