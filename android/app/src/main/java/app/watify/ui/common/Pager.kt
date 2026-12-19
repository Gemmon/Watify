package app.watify.ui.common

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.Page
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PagedState<out T>(
    val items: List<T> = emptyList(),
    /** First load or [Pager.retry]. */
    val isLoading: Boolean = false,
    /** Pull-to-refresh. */
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val endReached: Boolean = false,
    /** Failure of the first page, also of a refresh over a list that stays. */
    val error: String? = null,
    val loadMoreError: String? = null,
)

/** A list read by cursor: rules L in docs/mobile/android-contract.md. Call it from one thread. */
class Pager<T>(
    private val scope: CoroutineScope,
    private val translator: ErrorTranslator,
    private val key: (T) -> Any,
    /** Called right after every change of state, for a screen that keeps the list in its own state. */
    private val onChange: (PagedState<T>) -> Unit = {},
    private val onFailure: (ApiFailure) -> Unit = {},
    private val fetch: suspend (cursor: String?) -> ApiResult<Page<T>>,
) {
    private val _state = MutableStateFlow(PagedState<T>())
    val state: StateFlow<PagedState<T>> = _state.asStateFlow()

    private var cursor: String? = null
    private var firstJob: Job? = null
    private var moreJob: Job? = null

    fun start() = loadFirst(refreshing = false)

    fun refresh() {
        if (busy()) return
        loadFirst(refreshing = true)
    }

    /** Like [refresh], but drops an answer still on its way: it may be older than the change. */
    fun reload() = loadFirst(refreshing = _state.value.items.isNotEmpty())

    fun retry() {
        if (busy()) return
        loadFirst(refreshing = false)
    }

    /**
     * Loads the first page of another list (a new search), dropping answers still on their way.
     * The items shown stay until the new ones arrive; they do not page on meanwhile.
     */
    fun restart() {
        cursor = null
        set { it.copy(endReached = true) }
        loadFirst(refreshing = false)
    }

    /** Forgets everything, also answers still on their way (another user signed in). */
    fun reset() {
        firstJob?.cancel()
        moreJob?.cancel()
        cursor = null
        set { PagedState() }
    }

    fun loadMore() {
        val s = _state.value
        if (busy() || s.isLoadingMore || s.endReached || s.items.isEmpty()) return
        set { it.copy(isLoadingMore = true, loadMoreError = null) }
        moreJob = scope.launch {
            when (val result = fetch(cursor)) {
                is ApiResult.Success -> {
                    cursor = result.value.next
                    set { state ->
                        val known = state.items.mapTo(HashSet(), key)
                        state.copy(
                            items = state.items + result.value.items.filter { known.add(key(it)) },
                            isLoadingMore = false,
                            endReached = result.value.next == null,
                        )
                    }
                }
                is ApiResult.Failure -> set {
                    it.copy(isLoadingMore = false, loadMoreError = translator.translate(result.failure))
                }
            }
        }
    }

    /** Changes the loaded items in place (a removed, edited or added one). */
    fun edit(change: (List<T>) -> List<T>) = set { it.copy(items = change(it.items)) }

    private fun busy(): Boolean = _state.value.let { it.isLoading || it.isRefreshing }

    private fun loadFirst(refreshing: Boolean) {
        moreJob?.cancel()
        firstJob?.cancel()
        set {
            it.copy(
                isLoading = !refreshing,
                isRefreshing = refreshing,
                isLoadingMore = false,
                error = if (refreshing) it.error else null,
            )
        }
        firstJob = scope.launch {
            when (val result = fetch(null)) {
                is ApiResult.Success -> {
                    cursor = result.value.next
                    set {
                        PagedState(items = result.value.items.distinctBy(key), endReached = result.value.next == null)
                    }
                }
                is ApiResult.Failure -> {
                    set {
                        it.copy(isLoading = false, isRefreshing = false, error = translator.translate(result.failure))
                    }
                    onFailure(result.failure)
                }
            }
        }
    }

    private fun set(change: (PagedState<T>) -> PagedState<T>) {
        _state.update(change)
        onChange(_state.value)
    }
}
