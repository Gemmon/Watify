package app.watify.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.map
import app.watify.core.settings.TempoTickStore
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackSort
import app.watify.data.tracks.TracksRepository
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.PLAYLIST_MAX_TRACKS
import app.watify.ui.common.checkSearchQuery
import app.watify.ui.search.BPM_DOMAIN
import app.watify.ui.search.DEFAULT_TEMPO
import app.watify.ui.search.TYPING_PAUSE_MS
import app.watify.ui.search.tempoFilters
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
    /** Where the slider rests; it filters only while [anyBpm] is off (#178). */
    val tempo: Int = DEFAULT_TEMPO,
    val anyBpm: Boolean = true,
    /** The tempo the results are for; null means any. */
    val submittedTempo: Int? = null,
    /** Whether the slider ticks in its tempo while it moves. */
    val tick: Boolean = true,
    val results: List<Track> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    /** Tracks already in the playlist. The same track may be added again. */
    val presentIds: Set<String> = emptySet(),
    val isFull: Boolean = false,
    /** One track at a time (Y2). */
    val addingId: String? = null,
    val addError: String? = null,
) {
    /** The tempo to look for; null for any. */
    val chosenTempo: Int? get() = tempo.takeUnless { anyBpm }
}

/** The "Add tracks" panel of a playlist: one page of the newest tracks or of a search, in any tempo or around one. */
class AddTracksViewModel(
    private val playlistId: String,
    private val tracks: TracksRepository,
    private val playlists: PlaylistsRepository,
    private val translator: ErrorTranslator,
    private val tickStore: TempoTickStore,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AddTracksUiState())
    val uiState: StateFlow<AddTracksUiState> = _uiState.asStateFlow()

    private val _added = Channel<Track>(Channel.BUFFERED)

    /** Tracks that are in the playlist now. */
    val added: Flow<Track> = _added.receiveAsFlow()

    private var resultsJob: Job? = null
    private var tempoJob: Job? = null

    init {
        viewModelScope.launch {
            tickStore.load()
            tickStore.on.collect { on -> _uiState.update { it.copy(tick = on) } }
        }
        load(null)
    }

    fun onQueryChange(text: String) = _uiState.update { it.copy(query = text, queryError = null) }

    /** The slider moved, which also turns "Any BPM" off. */
    fun onTempoChange(tempo: Int) = changeTempo { it.copy(tempo = tempo.coerceIn(BPM_DOMAIN), anyBpm = false) }

    fun onAnyBpmChange(any: Boolean) = changeTempo { it.copy(anyBpm = any) }

    fun setTick(on: Boolean) {
        viewModelScope.launch { tickStore.set(on) }
    }

    /** Looks for the tempo once it rests, for the phrase of the results: one being typed waits for "Search". */
    private fun changeTempo(change: (AddTracksUiState) -> AddTracksUiState) {
        _uiState.update(change)
        tempoJob?.cancel()
        tempoJob = viewModelScope.launch {
            delay(TYPING_PAUSE_MS)
            val s = _uiState.value
            if (s.chosenTempo != s.submittedTempo) load(s.submittedQuery)
        }
    }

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
        // Cancelling drops the answer for an earlier phrase or tempo.
        resultsJob?.cancel()
        val tempo = _uiState.value.chosenTempo
        val filters = tempoFilters(tempo)
        _uiState.update { it.copy(submittedQuery = query, submittedTempo = tempo, isLoading = true, error = null, queryError = null) }
        resultsJob = viewModelScope.launch {
            val result = if (query == null) tracks.list(TrackSort.New, filters) else tracks.search(query, filters).map { it.tracks }
            _uiState.update {
                when (result) {
                    is ApiResult.Success -> it.copy(results = result.value.items, isLoading = false)
                    is ApiResult.Failure -> it.copy(isLoading = false, error = translator.translate(result.failure))
                }
            }
        }
    }
}
