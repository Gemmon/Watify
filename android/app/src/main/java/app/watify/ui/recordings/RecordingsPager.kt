package app.watify.ui.recordings

import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.recordings.RecordingPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Wspólne stronicowanie listy nagrań (LS dla najnowszych, TR dla rankingu).
 *
 * Następny offset = offset ostatniej wczytanej strony + liczba zwróconych elementów; koniec, gdy
 * następny offset ≥ total albo strona pusta; przy doklejaniu pomijane są id już obecne.
 */
internal class RecordingsPager(
    private val scope: CoroutineScope,
    private val translator: ErrorTranslator,
    private val pageSize: Int,
    /** Wołane synchronicznie po każdej zmianie stanu (wyszukiwarka, profil przenoszą stan do własnego). */
    private val onChange: (RecordingsUiState) -> Unit = {},
    private val fetch: suspend (limit: Int, offset: Int) -> ApiResult<RecordingPage>,
) {
    private val _uiState = MutableStateFlow(RecordingsUiState())
    val uiState: StateFlow<RecordingsUiState> = _uiState.asStateFlow()

    private var nextOffset = 0
    private var loadMoreJob: Job? = null

    /** Pierwsze ładowanie (LS1). */
    fun start() = loadFirstPage(refreshing = false)

    fun refresh() {
        val s = _uiState.value
        if (s.isLoading || s.isRefreshing) return
        loadFirstPage(refreshing = true)
    }

    fun retry() {
        val s = _uiState.value
        if (s.isLoading || s.isRefreshing) return
        loadFirstPage(refreshing = false)
    }

    fun loadMore() {
        val s = _uiState.value
        // LS8, LS7, LS13: w trakcie innego ładowania, po końcu listy lub przy pustej liście — nic.
        if (s.isLoading || s.isRefreshing || s.isLoadingMore || s.endReached || s.items.isEmpty()) return
        setState { it.copy(isLoadingMore = true, loadMoreError = null) }
        val offset = nextOffset
        loadMoreJob = scope.launch {
            when (val result = fetch(pageSize, offset)) {
                is ApiResult.Success -> {
                    val page = result.value
                    nextOffset = page.offset + page.items.size
                    setState { state ->
                        // LS12: pomijamy elementy już obecne na liście.
                        val known = state.items.mapTo(HashSet()) { it.id }
                        state.copy(
                            items = state.items + page.items.filter { known.add(it.id) },
                            isLoadingMore = false,
                            endReached = isEnd(page),
                        )
                    }
                }
                is ApiResult.Failure -> setState {
                    it.copy(isLoadingMore = false, loadMoreError = translator.translate(result.failure))
                }
            }
        }
    }

    /** Pierwsza strona: `refreshing` = pull-to-refresh (LS10–LS11), inaczej start/retry (LS1–LS5). */
    private fun loadFirstPage(refreshing: Boolean) {
        // Odświeżenie zastępuje listę — doładowanie starej strony nie ma już sensu.
        loadMoreJob?.cancel()
        loadMoreJob = null
        setState {
            it.copy(
                isLoading = !refreshing,
                isRefreshing = refreshing,
                isLoadingMore = false,
                error = if (refreshing) it.error else null,
            )
        }
        scope.launch {
            when (val result = fetch(pageSize, 0)) {
                is ApiResult.Success -> {
                    val page = result.value
                    nextOffset = page.offset + page.items.size
                    setState {
                        it.copy(
                            items = page.items.distinctBy { r -> r.id },
                            isLoading = false,
                            isRefreshing = false,
                            endReached = isEnd(page),
                            error = null,
                            loadMoreError = null,
                        )
                    }
                }
                is ApiResult.Failure -> setState {
                    it.copy(isLoading = false, isRefreshing = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private inline fun setState(transform: (RecordingsUiState) -> RecordingsUiState) {
        _uiState.update(transform)
        onChange(_uiState.value)
    }

    private fun isEnd(page: RecordingPage): Boolean = page.items.isEmpty() || nextOffset >= page.total
}
