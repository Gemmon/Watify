package app.watify.ui.tracks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.Page
import app.watify.data.tracks.Track
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import kotlinx.coroutines.flow.StateFlow

/** Any list of tracks that only differs in where its pages come from. */
class TracksViewModel(
    translator: ErrorTranslator,
    fetch: suspend (cursor: String?) -> ApiResult<Page<Track>>,
) : ViewModel() {
    private val pager = Pager(viewModelScope, translator, key = Track::id, fetch = fetch)
    val uiState: StateFlow<PagedState<Track>> = pager.state

    init {
        pager.start()
    }

    fun refresh() = pager.refresh()
    fun loadMore() = pager.loadMore()
    fun retry() = pager.retry()
}
