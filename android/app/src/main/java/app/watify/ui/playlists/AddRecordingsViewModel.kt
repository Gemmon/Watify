package app.watify.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingsRepository
import app.watify.ui.common.PLAYLIST_MAX_RECORDINGS
import app.watify.ui.common.SearchQueryCheck
import app.watify.ui.common.checkSearchQuery
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddRecordingsUiState(
    val query: String = "",
    val queryError: String? = null,
    /** Fraza, dla której pokazane są wyniki; null = najnowsze nagrania. */
    val submittedQuery: String? = null,
    val results: List<Recording> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    /** Id nagrań, które już są w playliście (z onPlaylist i udanych dodań). */
    val presentIds: Set<String> = emptySet(),
    /** itemCount >= PLAYLIST_MAX_RECORDINGS. */
    val isFull: Boolean = false,
    /** Trwa dodawanie tego nagrania (jedno naraz). */
    val addingId: String? = null,
    val addError: String? = null,
)

sealed interface AddRecordingsEffect {
    data class Added(val entry: PlaylistEntry) : AddRecordingsEffect
}

/**
 * Panel „Dodaj nagrania” na ekranie playlisty — AR w docs/mobile-spec.md. Jedna strona wyników
 * ([resultsLimit]) bez doładowania: najnowsze (`list`) albo wyszukiwanie (`search`).
 */
class AddRecordingsViewModel(
    private val playlistId: String,
    private val recordings: RecordingsRepository,
    private val playlists: PlaylistsRepository,
    private val translator: ErrorTranslator,
    private val resultsLimit: Int = 20,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AddRecordingsUiState())
    val uiState: StateFlow<AddRecordingsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<AddRecordingsEffect>(Channel.BUFFERED)
    val effects: Flow<AddRecordingsEffect> = _effects.receiveAsFlow()

    private var resultsJob: Job? = null
    private var generation = 0

    init {
        load(null) // AR1
    }

    fun onQueryChange(text: String) {
        _uiState.update { it.copy(query = text, queryError = null) } // AR3
    }

    fun submit() {
        when (val check = checkSearchQuery(_uiState.value.query)) {
            is SearchQueryCheck.Invalid -> _uiState.update { it.copy(queryError = check.message) } // AR4
            is SearchQueryCheck.Ok -> {
                _uiState.update { it.copy(queryError = null) }
                load(check.query) // AR5, AR6
            }
        }
    }

    fun retry() {
        val s = _uiState.value
        if (s.error == null || s.isLoading) return // AR2
        load(s.submittedQuery)
    }

    fun add(recording: Recording) {
        val s = _uiState.value
        if (s.addingId != null || recording.id in s.presentIds || s.isFull) return // AR11
        _uiState.update { it.copy(addingId = recording.id, addError = null) }
        viewModelScope.launch {
            when (val result = playlists.addItem(playlistId, recording.id)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(addingId = null, presentIds = it.presentIds + recording.id) } // AR9
                    _effects.trySend(AddRecordingsEffect.Added(result.value))
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(addingId = null, addError = translator.translate(result.failure)) // AR10
                }
            }
        }
    }

    /** Bieżąca playlista (WatifyNavHost woła przy każdej zmianie) — presentIds i isFull. */
    fun onPlaylist(playlist: Playlist) {
        // AR8: wpisy po usuniętych nagraniach nie mają id nagrania.
        val present = playlist.items.mapNotNullTo(HashSet()) { it.recording?.id }
        _uiState.update { it.copy(presentIds = present, isFull = playlist.itemCount >= PLAYLIST_MAX_RECORDINGS) }
    }

    /** Wyniki dla [query] (null = najnowsze); odpowiedź wcześniejszego żądania jest pomijana (AR7). */
    private fun load(query: String?) {
        resultsJob?.cancel()
        val gen = ++generation
        _uiState.update { it.copy(submittedQuery = query, isLoading = true, error = null) }
        resultsJob = viewModelScope.launch {
            val result = if (query == null) {
                recordings.list(resultsLimit, 0)
            } else {
                recordings.search(query, resultsLimit, 0)
            }
            if (gen != generation) return@launch
            when (result) {
                is ApiResult.Success -> _uiState.update { it.copy(results = result.value.items, isLoading = false) }
                // LUKA: spec nie mówi, co z poprzednimi wynikami przy błędzie — zostają w stanie, ekran
                // pokazuje zamiast nich komunikat z „Spróbuj ponownie”.
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isLoading = false, error = translator.translate(result.failure))
                }
            }
        }
    }
}
