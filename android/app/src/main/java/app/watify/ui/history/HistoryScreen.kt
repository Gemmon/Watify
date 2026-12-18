package app.watify.ui.history

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.history.HistoryEntry
import app.watify.player.queue.ListenSource
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.OwnListViewModel
import app.watify.ui.common.WatIcons
import app.watify.ui.menu.MenuButton
import app.watify.ui.tracks.ListFooter
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.PlayableTrackRow
import app.watify.ui.tracks.RowActions

/** What the signed-in user played in the last 180 days, newest first, by day (#112, D-069). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryScreen(
    viewModel: OwnListViewModel<HistoryEntry>,
    actions: RowActions,
    onLogin: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val blocked = LocalBlockedUsers.current
    val list = state.list.let { l ->
        if (blocked.isEmpty()) l else l.copy(items = l.items.filter { it.track.ownerId !in blocked })
    }
    val days = remember(list.items) { groupByDay(list.items) }
    val listState = rememberLazyListState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LoadMoreEffect(listState, list, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.history_title)) }, navigationIcon = { MenuButton() }) },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        if (state.isGuest) {
            CenteredMessage(stringResource(R.string.history_log_in_to_see_what), content, stringResource(R.string.login_title), onLogin, WatIcons.History)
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
                when {
                    list.items.isEmpty() && list.isLoading -> item(key = "loading") {
                        LoadingBox(Modifier.fillParentMaxWidth().padding(vertical = 32.dp))
                    }
                    list.items.isEmpty() && list.error != null -> item(key = "fullError") {
                        ErrorScreen(list.error, onRetry = viewModel::retry, modifier = Modifier.fillParentMaxWidth())
                    }
                    list.items.isEmpty() && list.endReached -> item(key = "empty") {
                        CenteredMessage(
                            stringResource(R.string.history_nothing_here_yet_tracks_you),
                            Modifier.fillParentMaxWidth(),
                            icon = WatIcons.History,
                        )
                    }
                    else -> {
                        item(key = "note") {
                            Text(
                                stringResource(R.string.history_only_you_see_it_it),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        list.error?.let { error ->
                            item(key = "error") { ErrorMessage(error, Modifier.padding(vertical = 8.dp)) }
                        }
                        days.forEach { day ->
                            item(key = "day:${day.key}") {
                                Text(
                                    day.label?.let { stringResource(it.id) } ?: day.dateLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() },
                                )
                            }
                            val tracks = day.entries.map { it.track }
                            itemsIndexed(day.entries, key = { _, entry -> entry.key }) { index, entry ->
                                PlayableTrackRow(
                                    tracks,
                                    index,
                                    player = actions.player,
                                    // A track comes back many times here: no row is marked as the one playing.
                                    current = null,
                                    onOpenTrack = actions.onOpenTrack,
                                    onOpenProfile = actions.onOpenProfile,
                                    onAddToPlaylist = actions.onAddToPlaylist,
                                    // A list the listener made, as on the web's history page.
                                    listenSource = ListenSource.PLAYLIST,
                                    detail = stringResource(R.string.history_played_at, timeOfDay(entry.playedAtMillis)),
                                )
                            }
                        }
                        item(key = "footer") { ListFooter(list, onRetry = viewModel::loadMore) }
                    }
                }
            }
        }
    }
}
