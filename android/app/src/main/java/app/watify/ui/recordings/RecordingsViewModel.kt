package app.watify.ui.recordings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.error.ErrorTranslator
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingsRepository
import kotlinx.coroutines.flow.StateFlow

data class RecordingsUiState(
    val items: List<Recording> = emptyList(),
    /** Pierwsze ładowanie / retry(). */
    val isLoading: Boolean = false,
    /** refresh() (pull-to-refresh). */
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val endReached: Boolean = false,
    /** Błąd pierwszego ładowania, retry() lub refresh(). */
    val error: String? = null,
    val loadMoreError: String? = null,
)

/** Lista najnowszych — LS w docs/mobile-spec.md (stronicowanie: [RecordingsPager]). */
class RecordingsViewModel(
    recordings: RecordingsRepository,
    translator: ErrorTranslator,
    pageSize: Int = 20,
) : ViewModel() {
    private val pager = RecordingsPager(viewModelScope, translator, pageSize) { limit, offset ->
        recordings.list(limit, offset)
    }
    val uiState: StateFlow<RecordingsUiState> = pager.uiState

    init {
        pager.start()
    }

    fun refresh() = pager.refresh()
    fun loadMore() = pager.loadMore()
    fun retry() = pager.retry()
}
