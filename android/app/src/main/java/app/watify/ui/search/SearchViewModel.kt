package app.watify.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.error.ErrorTranslator
import app.watify.data.recordings.RecordingsRepository
import app.watify.ui.common.SearchQueryCheck
import app.watify.ui.common.checkSearchQuery
import app.watify.ui.recordings.RecordingsPager
import app.watify.ui.recordings.RecordingsUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SearchUiState(
    /** Treść pola. */
    val query: String = "",
    /** `SearchQueryCheck.Invalid.message`. */
    val queryError: String? = null,
    /** Fraza, dla której pokazane są wyniki; null = brak wyszukiwania. */
    val submittedQuery: String? = null,
    val results: RecordingsUiState = RecordingsUiState(),
)

/**
 * Wyszukiwarka — SQ w docs/mobile-spec.md.
 *
 * Każde wyszukiwanie ma własny [RecordingsPager] we własnym zakresie potomnym `viewModelScope`;
 * nowe `submit()` anuluje poprzedni zakres, a zmiany stanu starego pagera nie są już przenoszone
 * do [uiState] (SQ13, SQ14).
 */
class SearchViewModel(
    private val recordings: RecordingsRepository,
    private val translator: ErrorTranslator,
    private val pageSize: Int = 20,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var pager: RecordingsPager? = null
    private var pagerScope: CoroutineScope? = null

    fun onQueryChange(text: String) {
        _uiState.update { it.copy(query = text, queryError = null) } // SQ2, SQ5
    }

    fun submit() {
        when (val check = checkSearchQuery(_uiState.value.query)) {
            // SQ3, SQ4: bez wywołania, wyniki bez zmian.
            is SearchQueryCheck.Invalid -> _uiState.update { it.copy(queryError = check.message) }
            is SearchQueryCheck.Ok -> {
                stopCurrent()
                val query = check.query
                if (query == null) {
                    // SQ12: pusta fraza — brak wyszukiwania.
                    _uiState.update { it.copy(queryError = null, submittedQuery = null, results = RecordingsUiState()) }
                } else {
                    startSearch(query) // SQ6, SQ13–SQ15
                }
            }
        }
    }

    // SQ16: bez wyszukiwania (pager == null) — ignorowane.
    fun refresh() {
        pager?.refresh()
    }

    fun loadMore() {
        pager?.loadMore()
    }

    fun retry() {
        pager?.retry()
    }

    private fun startSearch(query: String) {
        val parent = viewModelScope.coroutineContext
        val scope = CoroutineScope(parent + SupervisorJob(parent[Job]))
        lateinit var newPager: RecordingsPager
        newPager = RecordingsPager(
            scope = scope,
            translator = translator,
            pageSize = pageSize,
            onChange = { results ->
                // Odpowiedź dla poprzedniej frazy nie zmienia wyników bieżącej.
                if (pager === newPager) _uiState.update { it.copy(results = results) }
            },
        ) { limit, offset -> recordings.search(query, limit, offset) }
        pager = newPager
        pagerScope = scope
        _uiState.update { it.copy(queryError = null, submittedQuery = query, results = RecordingsUiState()) }
        newPager.start()
    }

    private fun stopCurrent() {
        pagerScope?.cancel()
        pagerScope = null
        pager = null
    }
}
