package app.watify.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.users.FollowList
import app.watify.data.users.UserProfile
import app.watify.player.queue.ListenSource
import app.watify.ui.common.ActionButton
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.coverPalette
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.LinkButton
import app.watify.ui.common.listPadding
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.oklchToSrgb
import app.watify.ui.common.PlaylistListItem
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.UserAvatar
import app.watify.ui.common.WatIcons
import app.watify.ui.menu.BackButton
import app.watify.ui.player.currentTrack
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
    val current = currentTrack(actions.player)
    val listState = rememberLazyListState()
    val emptyTracksText = stringResource(R.string.profile_no_tracks_yet)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LoadMoreEffect(listState, state.tracks, onLoadMore = viewModel::loadMoreTracks)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(profile?.displayName ?: stringResource(R.string.profile_profile), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (profile != null && !state.isOwn && onReport != null) {
                        RowMoreMenu(
                            profile.displayName,
                            listOf(
                                RowMenuItem(stringResource(R.string.navigation_report), WatIcons.Report, onClick = onReport),
                                RowMenuItem(stringResource(R.string.profile_block), WatIcons.Block, enabled = !state.isBusy, destructive = true, onClick = viewModel::requestBlock),
                            ),
                        )
                    }
                },
            )
        },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        when {
            state.notFound -> CenteredMessage(stringResource(R.string.profile_this_profile_does_not_exist), content, stringResource(R.string.playlist_go_back), onBack)
            profile == null && state.error != null ->
                ErrorScreen(state.error.orEmpty(), onRetry = viewModel::retry, modifier = content)
            profile == null -> LoadingBox(content)
            else -> PullToRefreshBox(
                isRefreshing = state.tracks.isRefreshing || state.playlists.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = listPadding(padding),
                ) {
                    item(key = "header") { ProfileHeader(state, profile, viewModel::toggleFollow, onOpenFollows) }
                    playlistsSection(state, viewModel, onOpenPlaylist)
                    item(key = "tracksHeader") { Heading(stringResource(R.string.common_tracks)) }
                    trackItems(
                        state.tracks, current, actions,
                        emptyText = emptyTracksText,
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
            title = stringResource(R.string.profile_block_confirm, profile.displayName),
            text = stringResource(R.string.profile_block_explanation),
            confirmLabel = stringResource(R.string.profile_block),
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
    item(key = "playlistsHeader") { Heading(stringResource(R.string.playlist_playlists)) }
    items(playlists.items, key = { "playlist:" + it.id }) { playlist ->
        PlaylistListItem(playlist, onClick = { onOpenPlaylist(playlist.id) }, modifier = Modifier.padding(bottom = 8.dp))
    }
    item(key = "playlistsFooter") {
        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (playlists.error ?: playlists.loadMoreError)?.let { ErrorMessage(it) }
            if (playlists.items.isEmpty()) {
                SecondaryButton(onClick = viewModel::retryPlaylists) { Text(stringResource(R.string.common_retry)) }
            } else if (!playlists.endReached) {
                LinkButton(onClick = viewModel::loadMorePlaylists, enabled = !playlists.isLoadingMore) {
                    Text(stringResource(R.string.profile_show_more_playlists))
                }
            }
        }
    }
}

private val HeaderAvatarSize = 96.dp

/** From this font scale on the name gets the whole width, under the picture, as on a playlist. */
private const val LARGE_FONT = 1.3f

/** A panel in the user's colour with a large picture: the own one, or the initial of anybody else. */
@Composable
private fun ProfileHeader(
    state: ProfileUiState,
    profile: UserProfile,
    onToggleFollow: () -> Unit,
    onOpenFollows: (FollowList) -> Unit,
) {
    val color = remember(profile.id) { Color(0xFF000000.toInt() or oklchToSrgb(coverPalette(profile.id).band)) }
    Column(
        Modifier
            .padding(bottom = 8.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.45f), color.copy(alpha = 0f))))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (LocalDensity.current.fontScale >= LARGE_FONT) {
            UserAvatar(profile.displayName, state.avatarUrl, HeaderAvatarSize)
            ProfileFacts(profile, onOpenFollows)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                UserAvatar(profile.displayName, state.avatarUrl, HeaderAvatarSize)
                ProfileFacts(profile, onOpenFollows, Modifier.weight(1f))
            }
        }
        if (state.isOwn) {
            Text(
                stringResource(R.string.profile_private_content_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        } else if (profile.followedByMe) {
            SecondaryButton(onClick = onToggleFollow, enabled = !state.isBusy) { Text(stringResource(R.string.profile_unfollow)) }
        } else {
            ActionButton(onClick = onToggleFollow, enabled = !state.isBusy) { Text(stringResource(R.string.profile_follow)) }
        }
        (state.actionError ?: state.error)?.let { ErrorMessage(it) }
    }
}

/** The name, and who follows and is followed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileFacts(profile: UserProfile, onOpenFollows: (FollowList) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            profile.displayName,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow {
            LinkButton(onClick = { onOpenFollows(FollowList.Followers) }) {
                Text(pluralStringResource(R.plurals.profile_follower_count, profile.followers, profile.followers))
            }
            LinkButton(onClick = { onOpenFollows(FollowList.Following) }) { Text(stringResource(R.string.profile_following_count, profile.following)) }
        }
    }
}
