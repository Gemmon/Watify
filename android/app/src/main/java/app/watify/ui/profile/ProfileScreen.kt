package app.watify.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.users.FollowList
import app.watify.data.users.UserProfile
import app.watify.player.queue.ListenSource
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LinkButton
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PlaylistListItem
import app.watify.ui.common.RETRY
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.countLabel
import app.watify.ui.menu.BackAndMenuButtons
import app.watify.ui.player.currentTrackId
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.RowMoreMenu
import app.watify.ui.tracks.trackItems

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileScreen(
    viewModel: ProfileViewModel,
    actions: RowActions,
    onOpenPlaylist: (String) -> Unit,
    onOpenFollows: (FollowList) -> Unit,
    /** null for a guest. */
    onReport: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val profile = state.profile
    val currentId = currentTrackId(actions.player)
    val listState = rememberLazyListState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LoadMoreEffect(listState, state.tracks, onLoadMore = viewModel::loadMoreTracks)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(profile?.displayName ?: "Profile", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackAndMenuButtons(onBack) },
                actions = {
                    if (profile != null && !state.isOwn && onReport != null) {
                        RowMoreMenu(
                            profile.displayName,
                            listOf(
                                RowMenuItem("Report", Icons.Default.Warning, onClick = onReport),
                                RowMenuItem("Block", Icons.Default.Close, enabled = !state.isBusy, onClick = viewModel::requestBlock),
                            ),
                        )
                    }
                },
            )
        },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        when {
            state.notFound -> CenteredMessage("This profile does not exist.", content, "Go back", onBack)
            profile == null && state.error != null ->
                ErrorScreen(state.error.orEmpty(), onRetry = viewModel::retry, modifier = content)
            profile == null -> LoadingBox(content)
            else -> PullToRefreshBox(
                isRefreshing = state.tracks.isRefreshing || state.playlists.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = content,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    item(key = "header") { ProfileHeader(state, profile, viewModel::toggleFollow, onOpenFollows) }
                    playlistsSection(state, viewModel, onOpenPlaylist)
                    item(key = "tracksHeader") { Heading("Tracks") }
                    trackItems(
                        state.tracks, currentId, actions,
                        emptyText = "No tracks yet.",
                        listenSource = ListenSource.TRACK,
                        onRetry = viewModel::retryTracks,
                        onLoadMore = viewModel::loadMoreTracks,
                        showProfile = false,
                    )
                }
            }
        }
    }
    if (state.confirmBlock && profile != null) {
        ConfirmDialog(
            title = "Block ${profile.displayName}?",
            text = "You will not see each other’s tracks, playlists and comments, and any follows between you end. " +
                "You can unblock later in Settings.",
            confirmLabel = "Block",
            onConfirm = viewModel::confirmBlock,
            onDismiss = viewModel::cancelBlock,
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp).semantics { heading() },
    )
}

/** Hidden while there is nothing to show. */
private fun LazyListScope.playlistsSection(
    state: ProfileUiState,
    viewModel: ProfileViewModel,
    onOpenPlaylist: (String) -> Unit,
) {
    val playlists = state.playlists
    if (playlists.items.isEmpty() && playlists.error == null) return
    item(key = "playlistsHeader") { Heading("Playlists") }
    items(playlists.items, key = { "playlist:" + it.id }) { playlist ->
        PlaylistListItem(playlist, onClick = { onOpenPlaylist(playlist.id) }, modifier = Modifier.padding(bottom = 8.dp))
    }
    item(key = "playlistsFooter") {
        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (playlists.error ?: playlists.loadMoreError)?.let { ErrorMessage(it) }
            if (playlists.items.isEmpty()) {
                SecondaryButton(onClick = viewModel::retryPlaylists) { Text(RETRY) }
            } else if (!playlists.endReached) {
                LinkButton(onClick = viewModel::loadMorePlaylists, enabled = !playlists.isLoadingMore) {
                    Text("Show more playlists")
                }
            }
        }
    }
}

@Composable
private fun ProfileHeader(
    state: ProfileUiState,
    profile: UserProfile,
    onToggleFollow: () -> Unit,
    onOpenFollows: (FollowList) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            profile.displayName,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Row {
            LinkButton(onClick = { onOpenFollows(FollowList.Followers) }) {
                Text(countLabel(profile.followers, "follower"))
            }
            LinkButton(onClick = { onOpenFollows(FollowList.Following) }) { Text("${profile.following} following") }
        }
        if (state.isOwn) {
            Text(
                "You also see your private tracks and playlists here. Others do not.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (profile.followedByMe) {
            SecondaryButton(onClick = onToggleFollow, enabled = !state.isBusy) { Text("Unfollow") }
        } else {
            Button(onClick = onToggleFollow, enabled = !state.isBusy) { Text("Follow") }
        }
        (state.actionError ?: state.error)?.let { ErrorMessage(it) }
    }
}
