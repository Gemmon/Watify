package app.watify.ui.users

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.Page
import app.watify.data.users.ListedUser
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.describe
import app.watify.ui.menu.BackButton
import app.watify.ui.tracks.ListFooter
import app.watify.ui.tracks.LoadMoreEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Followers, followed or blocked users: they only differ in where the pages come from. */
class UserListViewModel(
    private val translator: ErrorTranslator,
    /** For the list of blocked users. */
    private val unblock: (suspend (userId: String) -> ApiResult<Unit>)? = null,
    fetch: suspend (cursor: String?) -> ApiResult<Page<ListedUser>>,
) : ViewModel() {
    private val pager = Pager(viewModelScope, translator, key = ListedUser::id, fetch = fetch)
    val uiState: StateFlow<PagedState<ListedUser>> = pager.state

    private val _unblocking = MutableStateFlow<Set<String>>(emptySet())
    val unblocking: StateFlow<Set<String>> = _unblocking.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        pager.start()
    }

    fun refresh() = pager.refresh()
    fun retry() = pager.retry()
    fun loadMore() = pager.loadMore()

    fun unblock(userId: String) {
        val call = unblock ?: return
        if (userId in _unblocking.value) return
        _unblocking.update { it + userId }
        _error.value = null
        viewModelScope.launch {
            when (val result = call(userId)) {
                is ApiResult.Success -> pager.edit { list -> list.filterNot { it.id == userId } }
                is ApiResult.Failure -> _error.value = translator.translate(result.failure)
            }
            _unblocking.update { it - userId }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserListScreen(
    title: String,
    emptyText: String,
    viewModel: UserListViewModel,
    onOpenProfile: (String) -> Unit,
    onBack: () -> Unit,
    canUnblock: Boolean = false,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val unblocking by viewModel.unblocking.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    LoadMoreEffect(listState, state, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = listPadding(padding, top = 16.dp)) {
                when {
                    state.items.isEmpty() && state.error != null -> item {
                        ErrorScreen(state.error.orEmpty(), onRetry = viewModel::retry, modifier = Modifier.fillParentMaxSize())
                    }
                    state.items.isEmpty() && state.endReached -> item {
                        CenteredMessage(emptyText, Modifier.fillParentMaxSize())
                    }
                    state.items.isEmpty() -> item { LoadingBox(Modifier.fillParentMaxSize()) }
                    else -> {
                        (error ?: state.error)?.let { message -> item(key = "error") { ErrorMessage(message) } }
                        items(state.items, key = { it.id }) { user ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    user.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(
                                            // The profile of a blocked user answers 404.
                                            if (canUnblock) Modifier
                                            else Modifier.clickable(role = Role.Button) { onOpenProfile(user.id) },
                                        )
                                        .padding(vertical = 16.dp),
                                )
                                if (canUnblock) {
                                    SecondaryButton(
                                        onClick = { viewModel.unblock(user.id) },
                                        enabled = user.id !in unblocking,
                                        modifier = Modifier.describe(stringResource(R.string.users_unblock, user.displayName)),
                                    ) { Text(stringResource(R.string.users_unblock_named)) }
                                }
                            }
                        }
                        item(key = "footer") { ListFooter(state, onRetry = viewModel::loadMore) }
                    }
                }
            }
        }
    }
}
