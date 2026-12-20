package app.watify.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.map
import app.watify.core.settings.TempoTickStore
import app.watify.data.Page
import app.watify.data.tracks.FoundUser
import app.watify.data.tracks.SearchSort
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackFilters
import app.watify.data.tracks.TracksRepository
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import app.watify.ui.common.checkSearchQuery
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val NOTES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** The tempos the slider offers (D-067). */
val BPM_DOMAIN = 40..220

/** The slider finds tracks this far below and above the chosen tempo (D-067). */
const val BPM_SPREAD = 10

/** Typing searches once it pauses this long (issue #167). */
const val TYPING_PAUSE_MS = 300L

/** Where the slider rests until a tempo is chosen. */
const val DEFAULT_TEMPO = 120

/** The scales of a key, as the API names them. */
const val MAJOR = "major"
const val MINOR = "minor"

/** The limits around [tempo]; null finds any. */
fun tempoFilters(tempo: Int?) = TrackFilters(
    bpmMin = tempo?.let { (it - BPM_SPREAD).toDouble() },
    bpmMax = tempo?.let { (it + BPM_SPREAD).toDouble() },
)

/** A filter that can be taken away on its own; the note and the scale are one. */
enum class SearchFilter { Genre, Tempo, Key }

data class SearchForm(
    val query: String = "",
    val genre: String? = null,
    /** Where the slider rests; it filters only while [anyBpm] is off, and stays put while it is on. */
    val tempo: Int = DEFAULT_TEMPO,
    val anyBpm: Boolean = true,
    val note: String? = null,
    /** [MAJOR] or [MINOR]; only together with [note]. */
    val scale: String? = null,
    val sort: SearchSort = SearchSort.Relevance,
) {
    /** The tempo searched for; null for any. */
    val chosenTempo: Int? get() = tempo.takeUnless { anyBpm }

    /** The slider moved: the tempo, within [BPM_DOMAIN], and "Any BPM" off. */
    fun withTempo(value: Int): SearchForm = copy(tempo = value.coerceIn(BPM_DOMAIN), anyBpm = false)

    val filters: TrackFilters
        get() = tempoFilters(chosenTempo).copy(
            genre = genre,
            key = note?.let { listOfNotNull(it, scale).joinToString(" ") },
        )

    /** The filters that are set, in the order they are shown. */
    val activeFilters: List<SearchFilter>
        get() = listOfNotNull(
            SearchFilter.Genre.takeIf { genre != null },
            SearchFilter.Tempo.takeIf { !anyBpm },
            SearchFilter.Key.takeIf { note != null },
        )

    /** Without [filter]; the slider stays where it rests. */
    fun without(filter: SearchFilter): SearchForm = when (filter) {
        SearchFilter.Genre -> copy(genre = null)
        SearchFilter.Tempo -> copy(anyBpm = true)
        SearchFilter.Key -> copy(note = null, scale = null)
    }
}

data class SearchUiState(
    val form: SearchForm = SearchForm(),
    val queryError: String? = null,
    val genres: List<String> = emptyList(),
    /** What the results are for; null before the first search. */
    val submitted: SearchForm? = null,
    val users: List<FoundUser> = emptyList(),
    val results: PagedState<Track> = PagedState(),
    /** Whether the slider ticks in its tempo while it moves. */
    val tick: Boolean = true,
)

class SearchViewModel(
    private val tracks: TracksRepository,
    private val translator: ErrorTranslator,
    private val tickStore: TempoTickStore,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private val pager = Pager(
        viewModelScope, translator, key = Track::id,
        onChange = { list -> _uiState.update { it.copy(results = list) } },
        fetch = ::fetch,
    )

    init {
        viewModelScope.launch {
            tickStore.load()
            tickStore.on.collect { on -> _uiState.update { it.copy(tick = on) } }
        }
        viewModelScope.launch {
            (tracks.genres() as? ApiResult.Success)?.let { result ->
                _uiState.update { state -> state.copy(genres = result.value.map { it.name }) }
            }
        }
    }

    private var typing: Job? = null

    fun onFormChange(change: (SearchForm) -> SearchForm) =
        _uiState.update { it.copy(form = change(it.form), queryError = null) }

    /**
     * The phrase changed: it is searched once typing pauses for [TYPING_PAUSE_MS], one request per
     * pause. It keeps the filters and the order of the last search; changes in the filters panel
     * still wait for "Search".
     */
    fun onQueryChange(text: String) {
        onFormChange { it.copy(query = text) }
        typing?.cancel()
        typing = viewModelScope.launch {
            delay(TYPING_PAUSE_MS)
            val state = _uiState.value
            search((state.submitted ?: SearchForm()).copy(query = state.form.query), typed = true)
        }
    }

    /** Takes one filter away and, when there are results, searches again at once. */
    fun removeFilter(filter: SearchFilter) = changeFilters { it.without(filter) }

    /** Clears the filters like [removeFilter]; the slider stays where it rests, as "Any BPM" turns on. */
    fun clearFilters() = changeFilters { SearchForm(query = it.query, sort = it.sort, tempo = it.tempo) }

    private fun changeFilters(change: (SearchForm) -> SearchForm) {
        onFormChange(change)
        ifSearched(::submit)
    }

    fun setTick(on: Boolean) {
        viewModelScope.launch { tickStore.set(on) }
    }

    /** "Search" or the keyboard's search action: the whole form, at once. */
    fun submit() {
        typing?.cancel()
        search(_uiState.value.form, typed = false)
    }

    private fun search(form: SearchForm, typed: Boolean) {
        val query = when (val check = checkSearchQuery(form.query)) {
            is FieldCheck.Invalid -> {
                _uiState.update { it.copy(queryError = check.message.resolve(translator)) }
                return
            }
            is FieldCheck.Ok -> check.value
        }
        val searched = form.copy(query = query.orEmpty())
        // A pause that changed nothing searched (a space typed at the end) sends nothing.
        if (typed && _uiState.value.submitted == searched) return
        if (query == null && form.activeFilters.isEmpty()) {
            pager.reset()
            _uiState.update { it.copy(submitted = null, users = emptyList()) }
            return
        }
        _uiState.update { it.copy(submitted = searched) }
        // The results shown stay until the new ones arrive; a request still running is cancelled.
        pager.restart()
    }

    fun refresh() = ifSearched { pager.refresh() }
    fun loadMore() = ifSearched { pager.loadMore() }
    fun retry() = ifSearched { pager.retry() }

    private fun ifSearched(action: () -> Unit) {
        if (_uiState.value.submitted != null) action()
    }

    private suspend fun fetch(cursor: String?): ApiResult<Page<Track>> {
        val form = _uiState.value.submitted ?: return ApiResult.Success(Page(emptyList(), null))
        val result = tracks.search(form.query.ifEmpty { null }, form.filters, form.sort, cursor = cursor)
        if (cursor == null && result is ApiResult.Success) {
            _uiState.update { it.copy(users = result.value.users) }
        }
        return result.map { it.tracks }
    }
}
