package app.watify.ui.tracks

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.tracks.Track
import app.watify.player.queue.ListenSource
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.OwnListViewModel
import app.watify.ui.menu.BackAndMenuButtons
import app.watify.ui.player.currentTrackId

/** The tracks the signed-in user likes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LikesScreen(
    viewModel: OwnListViewModel<Track>,
    actions: RowActions,
    onLogin: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val list = withoutBlocked(state.list)
    val currentId = currentTrackId(actions.player)
    val listState = rememberLazyListState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LoadMoreEffect(listState, list, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = { TopAppBar(title = { Text("Likes") }, navigationIcon = { BackAndMenuButtons(onBack) }) },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        if (state.isGuest) {
            CenteredMessage("Log in to see the tracks you like.", content, "Log in", onLogin)
            return@Scaffold
        }
        PullToRefreshBox(isRefreshing = list.isRefreshing, onRefresh = viewModel::refresh, modifier = content) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                trackItems(
                    list, currentId, actions,
                    emptyText = "You have not liked any tracks yet.",
                    listenSource = ListenSource.TRACK,
                    onRetry = viewModel::retry,
                    onLoadMore = viewModel::loadMore,
                )
            }
        }
    }
}
