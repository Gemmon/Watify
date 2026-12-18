package app.watify.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.Page
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OwnListUiState<T>(
    /** A guest has nothing here: the screen offers to log in. */
    val isGuest: Boolean = false,
    val list: PagedState<T> = PagedState(isLoading = true),
)

/** A list that belongs to the signed-in user (own playlists, likes). Another user starts it anew. */
class OwnListViewModel<T>(
    private val account: AccountRepository,
    translator: ErrorTranslator,
    key: (T) -> Any,
    /** Every value reads the list again. */
    changes: Flow<Unit> = emptyFlow(),
    fetch: suspend (cursor: String?) -> ApiResult<Page<T>>,
) : ViewModel() {
    private val _uiState = MutableStateFlow(OwnListUiState<T>())
    val uiState: StateFlow<OwnListUiState<T>> = _uiState.asStateFlow()

    private var userId: String? = null
    private var wasResumed = false
    private val pager = Pager(
        viewModelScope, translator, key,
        onChange = { list -> _uiState.update { it.copy(list = list) } },
        fetch = fetch,
    )

    init {
        viewModelScope.launch { account.session.collect(::onSession) }
        viewModelScope.launch { changes.collect { ifSignedIn { pager.reload() } } }
    }

    fun refresh() = ifSignedIn { pager.refresh() }
    fun retry() = ifSignedIn { pager.retry() }
    fun loadMore() = ifSignedIn { pager.loadMore() }

    /** Coming back to the screen reads the list again; entering it already does. */
    fun onResume() {
        if (wasResumed) refresh()
        wasResumed = true
    }

    private fun ifSignedIn(action: () -> Unit) {
        if (userId != null) action()
    }

    private fun onSession(session: SessionState) {
        val id = (session as? SessionState.LoggedIn)?.user?.id
        if (id != null && id == userId) return
        userId = id
        if (session is SessionState.Loading) return
        pager.reset()
        _uiState.update { it.copy(isGuest = session is SessionState.Guest) }
        if (id != null) pager.start()
    }
}
