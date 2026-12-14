package app.watify.ui.top

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.error.ErrorTranslator
import app.watify.data.ratings.RatingsRepository
import app.watify.ui.recordings.RecordingsPager
import app.watify.ui.recordings.RecordingsUiState
import kotlinx.coroutines.flow.StateFlow

/** Ranking najwyżej ocenianych — TR w docs/mobile-spec.md (stronicowanie jak LS). */
class TopRecordingsViewModel(
    ratings: RatingsRepository,
    translator: ErrorTranslator,
    pageSize: Int = 20,
) : ViewModel() {
    private val pager = RecordingsPager(viewModelScope, translator, pageSize) { limit, offset ->
        ratings.top(limit, offset)
    }
    val uiState: StateFlow<RecordingsUiState> = pager.uiState

    init {
        pager.start()
    }

    fun refresh() = pager.refresh()
    fun loadMore() = pager.loadMore()
    fun retry() = pager.retry()
}
