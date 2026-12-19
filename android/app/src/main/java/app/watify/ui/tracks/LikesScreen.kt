package app.watify.ui.tracks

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.tracks.Track
import app.watify.player.queue.ListenSource
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.common.OwnListViewModel
import app.watify.ui.common.PlayAllButton
import app.watify.ui.common.WatIcons
import app.watify.ui.menu.MenuButton
import app.watify.ui.player.currentTrack
import app.watify.ui.player.rememberListPlayback

/** The tracks the signed-in user likes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LikesScreen(
    viewModel: OwnListViewModel<Track>,
    actions: RowActions,
    onLogin: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val list = withoutBlocked(state.list)
    val current = currentTrack(actions.player)
    val listState = rememberLazyListState()
    val emptyTracksText = stringResource(R.string.likes_you_have_not_liked_any)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LoadMoreEffect(listState, list, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.menu_likes)) }, navigationIcon = { MenuButton() }) },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        if (state.isGuest) {
            CenteredMessage(stringResource(R.string.likes_log_in_to_see_the), content, stringResource(R.string.login_title), onLogin, WatIcons.Heart)
            return@Scaffold
        }
        PullToRefreshBox(
            isRefreshing = list.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = listPadding(padding),
            ) {
                val player = actions.player
                if (player != null && list.items.isNotEmpty()) {
                    item(key = "playAll") {
                        val playback = rememberListPlayback(player, list.items.map { it.id })
                        PlayAllButton(
                            isPlaying = playback == true,
                            onClick = {
                                if (playback == null) player.playFromList(list.items, 0, ListenSource.TRACK)
                                else player.togglePlayPause()
                            },
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                }
                trackItems(
                    list, current, actions,
                    emptyText = emptyTracksText,
                    listenSource = ListenSource.TRACK,
                    onRetry = viewModel::retry,
                    onLoadMore = viewModel::loadMore,
                    emptyIcon = WatIcons.Heart,
                )
            }
        }
    }
}
