package app.watify.ui.playlists

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.tracks.Visibility
import app.watify.player.queue.ListenSource
import app.watify.player.queue.enqueue
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.VisibilityBadge
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.common.formatDuration
import app.watify.ui.common.tracksLabel
import app.watify.ui.menu.BackButton
import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.currentTrackId
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.RowCover
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.RowMoreMenu
import app.watify.ui.tracks.rowCustomActions
import app.watify.ui.tracks.rowTapLabel
import app.watify.ui.tracks.trackMenuItems

/** One playlist, with the "Add tracks" panel while the owner has it open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(
    viewModel: PlaylistViewModel,
    addTracksViewModel: AddTracksViewModel,
    onOpenTrack: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onBack: () -> Unit,
    player: PlayerViewModel,
    /** null for a guest. */
    onAddToPlaylist: ((trackId: String) -> Unit)?,
    /** null for a guest and for the owner. */
    onReport: (() -> Unit)?,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val playlist = state.playlist
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        playlist?.title.takeUnless { state.notFound } ?: stringResource(R.string.playlist_playlist),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (onReport != null && playlist != null && !state.isOwner) {
                        RowMoreMenu(stringResource(R.string.playlist_this_playlist), listOf(RowMenuItem(stringResource(R.string.navigation_report), Icons.Filled.Warning, onClick = onReport)))
                    }
                },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when {
            state.notFound -> CenteredMessage(stringResource(R.string.playlist_this_playlist_does_not_exist), modifier, stringResource(R.string.playlist_go_back), onBack)
            playlist == null && state.error != null ->
                ErrorScreen(state.error.orEmpty(), onRetry = viewModel::retry, modifier = modifier)
            playlist == null -> LoadingBox(modifier)
            else -> PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = modifier,
            ) {
                PlaylistContent(state, playlist, viewModel, addTracksViewModel, onOpenTrack, onOpenProfile, player, onAddToPlaylist)
            }
        }
    }
    if (state.confirmDelete && playlist != null) {
        ConfirmDialog(
            title = stringResource(R.string.playlist_delete_this_playlist),
            text = stringResource(R.string.playlist, playlist.title),
            confirmLabel = stringResource(R.string.playlist_delete),
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::cancelDelete,
        )
    }
}

@Composable
private fun PlaylistContent(
    state: PlaylistUiState,
    playlist: Playlist,
    viewModel: PlaylistViewModel,
    addTracksViewModel: AddTracksViewModel,
    onOpenTrack: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    player: PlayerViewModel,
    onAddToPlaylist: ((String) -> Unit)?,
) {
    val addState by addTracksViewModel.uiState.collectAsStateWithLifecycle()
    val currentId = currentTrackId(player)
    val panelOpen = state.canEdit && state.isAddingTracks
    val blocked = LocalBlockedUsers.current
    val entries = remember(state.entries, blocked) { state.entries.filterNot { it.track.ownerId in blocked } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header") {
            PlaylistHeader(state, playlist, onOpenProfile, onPlay = { player.playPlaylist(playlist.id, entries) })
        }
        if (state.isOwner) {
            item(key = "manage") {
                when {
                    playlist.isRemoved -> ErrorMessage(stringResource(R.string.playlist_a_moderator_removed_this_playlist))
                    state.isEditing -> EditForm(state, viewModel)
                    else -> ManageActions(state, panelOpen, viewModel)
                }
            }
        }
        if (panelOpen) {
            addTracksPanel(addState, addTracksViewModel, onClose = viewModel::closeAddTracks, onOpenProfile)
        }
        state.entriesError?.let { error -> item(key = "entriesError") { ErrorMessage(error) } }
        if (entries.isEmpty()) {
            item(key = "empty") {
                CenteredMessage(
                    if (playlist.trackCount > 0) stringResource(R.string.playlist_none_of_its_tracks_is) else stringResource(R.string.playlist_this_playlist_is_empty),
                    Modifier.fillMaxWidth(),
                )
            }
        }
        // The same track may be in here more than once, so the position is the key.
        itemsIndexed(entries, key = { _, entry -> "entry-${entry.position}" }) { index, entry ->
            val isCurrent = entry.track.id == currentId
            EntryRow(
                number = index + 1,
                entry = entry,
                menuItems = trackMenuItems(
                    entry.track,
                    onOpenTrack,
                    onEnqueue = { player.enqueue(it, ListenSource.PLAYLIST) },
                    onAddToPlaylist = onAddToPlaylist,
                    onOpenProfile = onOpenProfile,
                ) + if (state.canEdit) {
                    entryActions(entry, index, entries.lastIndex, state.isBusy, viewModel)
                } else {
                    emptyList()
                },
                onTap = { player.onPlaylistEntryTap(playlist.id, entries, index, openPlayer = onOpenTrack) },
                onOpenProfile = onOpenProfile,
                isCurrent = isCurrent,
            )
        }
    }
}

@Composable
private fun entryActions(
    entry: PlaylistEntry,
    index: Int,
    lastIndex: Int,
    isBusy: Boolean,
    viewModel: PlaylistViewModel,
): List<RowMenuItem> = listOf(
    RowMenuItem(stringResource(R.string.playlist_move_up), Icons.Filled.KeyboardArrowUp, enabled = !isBusy && index > 0, dividerBefore = true) {
        viewModel.moveUp(entry.position)
    },
    RowMenuItem(stringResource(R.string.playlist_move_down), Icons.Filled.KeyboardArrowDown, enabled = !isBusy && index < lastIndex) {
        viewModel.moveDown(entry.position)
    },
    RowMenuItem(stringResource(R.string.playlist_remove_from_playlist), Icons.Filled.Close, enabled = !isBusy) { viewModel.remove(entry.position) },
)

@Composable
private fun PlaylistHeader(
    state: PlaylistUiState,
    playlist: Playlist,
    onOpenProfile: (String) -> Unit,
    onPlay: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            playlist.title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (playlist.visibility == Visibility.Private) VisibilityBadge()
        if (state.ownerName.isNotEmpty()) {
            AuthorLink(stringResource(R.string.playlist_by, state.ownerName), state.ownerName, playlist.ownerId, onOpenProfile)
        }
        Text(tracksLabel(playlist.trackCount), style = MaterialTheme.typography.bodySmall, color = muted)
        if (state.entries.isNotEmpty()) {
            Button(onClick = onPlay, modifier = Modifier.padding(top = 8.dp)) {
                Icon(WatIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.player_play), Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** A name that leads to a profile. */
@Composable
internal fun AuthorLink(text: String, name: String, userId: String, onOpenProfile: (String) -> Unit) {
    val label = stringResource(R.string.track_profile, name)
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = label, role = Role.Button) { onOpenProfile(userId) }
            .semantics { contentDescription = label }
            .padding(vertical = 4.dp, horizontal = 2.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManageActions(state: PlaylistUiState, panelOpen: Boolean, viewModel: PlaylistViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!panelOpen) {
                Button(onClick = viewModel::openAddTracks, enabled = !state.isDeleting) { Text(stringResource(R.string.playlist_add_tracks)) }
            }
            SecondaryButton(onClick = viewModel::startEdit, enabled = !state.isDeleting) { Text(stringResource(R.string.playlist_edit)) }
            SecondaryButton(
                onClick = viewModel::requestDelete,
                enabled = !state.isDeleting,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(if (state.isDeleting) stringResource(R.string.playlist_deleting) else stringResource(R.string.playlist_delete)) }
        }
        state.deleteError?.let { ErrorMessage(it) }
    }
}

@Composable
private fun EditForm(state: PlaylistUiState, viewModel: PlaylistViewModel) {
    WatCard(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PlaylistFormFields(
                title = state.titleDraft,
                onTitleChange = viewModel::onTitleChange,
                titleError = state.titleError,
                visibility = state.visibilityDraft,
                onVisibilityChange = viewModel::onVisibilityChange,
                enabled = !state.isSaving,
            )
            state.saveError?.let { ErrorMessage(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = viewModel::save, enabled = !state.isSaving) {
                    Text(if (state.isSaving) stringResource(R.string.common_saving) else stringResource(R.string.playlist_save))
                }
                SecondaryButton(onClick = viewModel::cancelEdit, enabled = !state.isSaving) { Text(stringResource(R.string.common_cancel)) }
            }
        }
    }
}

@Composable
private fun EntryRow(
    number: Int,
    entry: PlaylistEntry,
    menuItems: List<RowMenuItem>,
    onTap: () -> Unit,
    onOpenProfile: (String) -> Unit,
    isCurrent: Boolean,
) {
    val track = entry.track
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .clickable(onClickLabel = stringResource(rowTapLabel(isCurrent)), onClick = onTap)
                .fillMaxWidth()
                .rowCustomActions(menuItems)
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.playlist_position, number),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 24.dp),
            )
            RowCover(track, isCurrent)
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) colors.tertiary else colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (track.authorName.isNotEmpty()) {
                        Column(Modifier.weight(1f, fill = false)) {
                            AuthorLink(track.authorName, track.authorName, track.ownerId, onOpenProfile)
                        }
                    }
                    Text(
                        track.durationSeconds?.let(::formatDuration).orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            RowMoreMenu(track.title, menuItems)
        }
    }
}
