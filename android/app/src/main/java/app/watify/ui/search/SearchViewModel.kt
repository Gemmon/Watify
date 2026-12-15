package app.watify.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.map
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
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val NOTES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** The ends of the tempo slider; a thumb at an end means no limit on that side. */
val BPM_DOMAIN = 40f..220f

data class SearchForm(
    val query: String = "",
    val genre: String? = null,
    val bpm: ClosedFloatingPointRange<Float> = BPM_DOMAIN,
    val note: String? = null,
    /** "major" or "minor"; only together with [note]. */
    val scale: String? = null,
    val sort: SearchSort = SearchSort.Relevance,
) {
    val filters: TrackFilters
        get() = TrackFilters(
            genre = genre,
            bpmMin = bpm.start.takeIf { it > BPM_DOMAIN.start }?.roundToInt()?.toDouble(),
            bpmMax = bpm.endInclusive.takeIf { it < BPM_DOMAIN.endInclusive }?.roundToInt()?.toDouble(),
            key = note?.let { listOfNotNull(it, scale).joinToString(" ") },
        )

    val filterCount: Int
        get() = filters.let { f -> listOf(f.genre, f.bpmMin ?: f.bpmMax, f.key).count { it != null } }
}

data class SearchUiState(
    val form: SearchForm = SearchForm(),
    val queryError: String? = null,
    val genres: List<String> = emptyList(),
    /** What the results are for; null before the first search. */
    val submitted: SearchForm? = null,
    val users: List<FoundUser> = emptyList(),
    val results: PagedState<Track> = PagedState(),
)

class SearchViewModel(
    private val tracks: TracksRepository,
    private val translator: ErrorTranslator,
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
            (tracks.genres() as? ApiResult.Success)?.let { result ->
                _uiState.update { state -> state.copy(genres = result.value.map { it.name }) }
            }
        }
    }

    fun onFormChange(change: (SearchForm) -> SearchForm) =
        _uiState.update { it.copy(form = change(it.form), queryError = null) }

    fun clearFilters() = onFormChange { SearchForm(query = it.query, sort = it.sort) }

    fun submit() {
        val form = _uiState.value.form
        val query = when (val check = checkSearchQuery(form.query)) {
            is FieldCheck.Invalid -> {
                _uiState.update { it.copy(queryError = check.message) }
                return
            }
            is FieldCheck.Ok -> check.value
        }
        pager.reset()
        if (query == null && form.filterCount == 0) {
            _uiState.update { it.copy(submitted = null, users = emptyList()) }
            return
        }
        _uiState.update { it.copy(submitted = form.copy(query = query.orEmpty()), users = emptyList()) }
        pager.start()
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
