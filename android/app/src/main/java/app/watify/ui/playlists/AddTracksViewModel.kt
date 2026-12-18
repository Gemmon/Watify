package app.watify.ui.playlists

import androidx.compose.foundation.lazy.items
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.map
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackSort
import app.watify.data.tracks.TracksRepository
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.PLAYLIST_MAX_TRACKS
import app.watify.ui.common.checkSearchQuery
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddTracksUiState(
    val query: String = "",
    val queryError: String? = null,
    /** The phrase the results are for; null means the newest tracks. */
    val submittedQuery: String? = null,
    val results: List<Track> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    /** Tracks already in the playlist. The same track may be added again. */
    val presentIds: Set<String> = emptySet(),
    val isFull: Boolean = false,
    /** One track at a time (Y2). */
    val addingId: String? = null,
    val addError: String? = null,
)

/** The "Add tracks" panel of a playlist: one page of the newest tracks or of a search. */
class AddTracksViewModel(
    private val playlistId: String,
    private val tracks: TracksRepository,
    private val playlists: PlaylistsRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AddTracksUiState())
    val uiState: StateFlow<AddTracksUiState> = _uiState.asStateFlow()

    private val _added = Channel<Track>(Channel.BUFFERED)

    /** Tracks that are in the playlist now. */
    val added: Flow<Track> = _added.receiveAsFlow()

    private var resultsJob: Job? = null

    init {
        load(null)
    }

    fun onQueryChange(text: String) = _uiState.update { it.copy(query = text, queryError = null) }

    fun submit() {
        when (val check = checkSearchQuery(_uiState.value.query)) {
            is FieldCheck.Invalid -> _uiState.update { it.copy(queryError = check.message.resolve(translator)) }
            is FieldCheck.Ok -> load(check.value)
        }
    }

    fun retry() {
        val s = _uiState.value
        if (s.error != null && !s.isLoading) load(s.submittedQuery)
    }

    fun add(track: Track) {
        val s = _uiState.value
        if (s.addingId != null || s.isFull) return
        _uiState.update { it.copy(addingId = track.id, addError = null) }
        viewModelScope.launch {
            val result = playlists.addTrack(playlistId, track.id)
            _uiState.update {
                when (result) {
                    is ApiResult.Success -> it.copy(addingId = null, presentIds = it.presentIds + track.id)
                    is ApiResult.Failure -> it.copy(addingId = null, addError = translator.translate(result.failure))
                }
            }
            if (result is ApiResult.Success) _added.trySend(track)
        }
    }

    /** The playlist as the screen shows it now. */
    fun onPlaylist(presentIds: Set<String>, trackCount: Int) =
        _uiState.update { it.copy(presentIds = presentIds, isFull = trackCount >= PLAYLIST_MAX_TRACKS) }

    private fun load(query: String?) {
        // Cancelling drops the answer for an earlier phrase.
        resultsJob?.cancel()
        _uiState.update { it.copy(submittedQuery = query, isLoading = true, error = null, queryError = null) }
        resultsJob = viewModelScope.launch {
            val result = if (query == null) tracks.list(TrackSort.New) else tracks.search(query).map { it.tracks }
            _uiState.update {
                when (result) {
                    is ApiResult.Success -> it.copy(results = result.value.items, isLoading = false)
                    is ApiResult.Failure -> it.copy(isLoading = false, error = translator.translate(result.failure))
                }
            }
        }
    }
}
