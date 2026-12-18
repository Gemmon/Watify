package app.watify.ui.playlists

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.BuildConfig
import app.watify.R
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistVisibility
import app.watify.player.queue.ListenSource
import app.watify.player.queue.enqueue
import app.watify.ui.common.ActionButton
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PlaylistCover
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.VisibilityIcon
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.common.coverPalette
import app.watify.ui.common.formatDuration
import app.watify.ui.common.oklchToSrgb
import app.watify.ui.common.playlistVisibilityLabel
import app.watify.ui.common.tracksLabel
import app.watify.ui.menu.BackButton
import app.watify.ui.navigation.playlistLink
import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.currentTrack
import app.watify.ui.player.rememberPlaylistPlayback
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.action
import app.watify.ui.theme.onAction
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.RowCover
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.RowMoreMenu
import app.watify.ui.tracks.playingState
import app.watify.ui.tracks.rowCustomActions
import app.watify.ui.tracks.rowTapLabel
import app.watify.ui.tracks.trackListFrame
import app.watify.ui.tracks.trackListShape
import app.watify.ui.tracks.trackMenuItems
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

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
                        RowMoreMenu(stringResource(R.string.playlist_this_playlist), listOf(RowMenuItem(stringResource(R.string.navigation_report), WatIcons.Report, onClick = onReport)))
                    }
                },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
        when {
            state.notFound -> CenteredMessage(stringResource(R.string.playlist_this_playlist_does_not_exist), modifier, stringResource(R.string.playlist_go_back), onBack)
            playlist == null && state.error != null ->
                ErrorScreen(state.error.orEmpty(), onRetry = viewModel::retry, modifier = modifier)
            playlist == null -> LoadingBox(modifier)
            else -> PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                // The bottom is not consumed, so with the keyboard open the list ends right above it.
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding.exceptBottom())
                    .consumeWindowInsets(padding.exceptBottom())
                    .imePadding(),
            ) {
                PlaylistContent(
                    state, playlist, viewModel, addTracksViewModel, onOpenTrack, onOpenProfile, player, onAddToPlaylist,
                    contentPadding = listPadding(padding, top = 16.dp),
                )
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
    contentPadding: PaddingValues,
) {
    val addState by addTracksViewModel.uiState.collectAsStateWithLifecycle()
    val current = currentTrack(player)
    val currentId = current?.id
    val playback = rememberPlaylistPlayback(player, playlist.id)
    val panelOpen = state.canEdit && state.isAddingTracks
    val blocked = LocalBlockedUsers.current
    val entries = remember(state.entries, blocked) { state.entries.filterNot { it.track.ownerId in blocked } }
    // While a row is dragged the list shows the order under the finger; on release the view
    // model takes the move (D-087).
    var rows by remember(entries) { mutableStateOf(entries) }
    var dragged by remember { mutableStateOf<PlaylistEntry?>(null) }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val fromIndex = rows.indexOfFirst { entryKey(it) == from.key }
        val toIndex = rows.indexOfFirst { entryKey(it) == to.key }
        if (fromIndex >= 0 && toIndex >= 0) rows = rows.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
    }
    val canDrag = state.canEdit && !panelOpen && entries.size > 1
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // No spacing here: the rows of the tracks are one card. The other items end with their own.
        contentPadding = contentPadding,
    ) {
        item(key = "header") {
            PlaylistHeader(
                state,
                playlist,
                playback = playback,
                leadTrackId = entries.firstOrNull { it.track.id == currentId }?.track?.id ?: entries.firstOrNull()?.track?.id,
                onOpenProfile = onOpenProfile,
                onPlay = {
                    if (playback == null) player.playPlaylist(playlist.id, entries) else player.togglePlayPause()
                },
            )
        }
        if (state.isOwner) {
            item(key = "manage") {
                Box(Modifier.padding(bottom = 8.dp)) {
                    when {
                        playlist.isRemoved -> ErrorMessage(stringResource(R.string.playlist_a_moderator_removed_this_playlist))
                        state.isEditing -> EditForm(state, viewModel)
                        else -> ManageActions(state, panelOpen, viewModel)
                    }
                }
            }
        }
        if (panelOpen) {
            addTracksPanel(addState, addTracksViewModel, onClose = viewModel::closeAddTracks, onOpenProfile)
        }
        state.entriesError?.let { error -> item(key = "entriesError") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) } }
        if (entries.isEmpty()) {
            item(key = "empty") {
                CenteredMessage(
                    if (playlist.trackCount > 0) stringResource(R.string.playlist_none_of_its_tracks_is) else stringResource(R.string.playlist_this_playlist_is_empty),
                    Modifier.fillMaxWidth(),
                    icon = WatIcons.Music,
                )
            }
        }
        // The same track may be in here more than once, so the position is the key.
        itemsIndexed(rows, key = { _, entry -> entryKey(entry) }, contentType = { _, _ -> "entry" }) { index, entry ->
            val isCurrent = entry.track.id == currentId
            ReorderableItem(reorderState, key = entryKey(entry), enabled = canDrag) { isDragging ->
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
                onTap = { player.onPlaylistEntryTap(playlist.id, rows, index, openPlayer = onOpenTrack) },
                onOpenProfile = onOpenProfile,
                isCurrent = isCurrent,
                isPlaying = isCurrent && current.isPlaying,
                isFirst = index == 0,
                isLast = index == rows.lastIndex,
                isDragging = isDragging,
                dragHandle = if (canDrag && state.canChangeEntries) {
                    {
                        IconButton(
                            onClick = {},
                            modifier = Modifier.draggableHandle(
                                onDragStarted = { dragged = entry },
                                onDragStopped = {
                                    val moved = dragged
                                    dragged = null
                                    val target = moved?.let { m -> entries.getOrNull(rows.indexOfFirst { it.position == m.position }) }
                                    if (moved != null && target != null) viewModel.moveTo(moved.position, target.position)
                                },
                            ),
                        ) {
                            Icon(WatIcons.Grip, contentDescription = stringResource(R.string.playlist_drag_track, entry.track.title))
                        }
                    }
                } else {
                    null
                },
            )
            }
        }
    }
}

private fun entryKey(entry: PlaylistEntry) = "entry-${entry.position}"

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

/**
 * The playlist's colour (D-087): the generated colour of the track that plays when it is in
 * the playlist, else of the first one; it fades to the next when the music moves on. Read it while
 * drawing: the fade then recomposes nothing.
 */
@Composable
private fun leadColor(leadTrackId: String?, playlistId: String): State<Color> {
    val target = remember(leadTrackId, playlistId) {
        Color(0xFF000000.toInt() or oklchToSrgb(coverPalette(leadTrackId ?: playlistId).band))
    }
    return animateColorAsState(target, tween(900), label = "playlist colour")
}

private val HeaderCoverSize = 120.dp

/** From this font scale on the title gets the whole width, under the cover. */
private const val LARGE_FONT = 1.3f

@Composable
private fun PlaylistHeader(
    state: PlaylistUiState,
    playlist: Playlist,
    /** See [rememberPlaylistPlayback]. */
    playback: Boolean?,
    leadTrackId: String?,
    onOpenProfile: (String) -> Unit,
    onPlay: () -> Unit,
) {
    val color = leadColor(leadTrackId, playlist.id)
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.playlist_share)
    Column(
        Modifier
            .padding(bottom = 8.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .drawBehind {
                drawRect(Brush.verticalGradient(listOf(color.value.copy(alpha = 0.45f), color.value.copy(alpha = 0f))))
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (LocalDensity.current.fontScale >= LARGE_FONT) {
            PlaylistCover(playlist.id, HeaderCoverSize)
            PlaylistFacts(state, playlist, onOpenProfile)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PlaylistCover(playlist.id, HeaderCoverSize)
                PlaylistFacts(state, playlist, onOpenProfile, Modifier.weight(1f))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.entries.isNotEmpty()) PlayAllButton(isPlaying = playback == true, onClick = onPlay)
            if (playlist.visibility != PlaylistVisibility.Private && !playlist.isRemoved) {
                IconButton(onClick = { context.startActivity(shareIntent(playlist, shareTitle)) }) {
                    Icon(Icons.Filled.Share, contentDescription = shareTitle)
                }
            }
        }
    }
}

/** The title, the owner, the number of tracks, and who may open it unless it is public. */
@Composable
private fun PlaylistFacts(
    state: PlaylistUiState,
    playlist: Playlist,
    onOpenProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        Text(
            playlist.title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        if (state.ownerName.isNotEmpty()) {
            AuthorLink(stringResource(R.string.playlist_by, state.ownerName), state.ownerName, playlist.ownerId, onOpenProfile)
        }
        Text(tracksLabel(playlist.trackCount), style = MaterialTheme.typography.bodySmall, color = colors.secondary)
        if (playlist.visibility != PlaylistVisibility.Public) {
            Row(
                Modifier.padding(top = 4.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // The text beside it says the same.
                VisibilityIcon(playlist.visibility, Modifier.clearAndSetSemantics {}, tint = colors.secondary)
                Text(
                    playlistVisibilityLabel(playlist.visibility),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.secondary,
                )
            }
        }
    }
}

/** Plays the playlist from its start; while it is in the player, pauses and resumes it (Y6). */
@Composable
private fun PlayAllButton(isPlaying: Boolean, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.action,
            contentColor = MaterialTheme.colorScheme.onAction,
        ),
        modifier = Modifier.size(56.dp),
    ) {
        Icon(
            if (isPlaying) WatIcons.Pause else WatIcons.Play,
            contentDescription = stringResource(if (isPlaying) R.string.player_pause else R.string.playlist_play_all),
            modifier = Modifier.size(28.dp),
        )
    }
}

/** The system's share sheet with the playlist's web address, which opens the app where it is installed. */
private fun shareIntent(playlist: Playlist, chooserTitle: String): Intent = Intent.createChooser(
    Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, playlist.title)
        putExtra(Intent.EXTRA_TEXT, playlistLink(playlist.id, BuildConfig.WEB_BASE_URL))
    },
    chooserTitle,
)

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
                SecondaryButton(onClick = viewModel::openAddTracks, enabled = !state.isDeleting) { Text(stringResource(R.string.playlist_add_tracks)) }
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
                ActionButton(onClick = viewModel::save, enabled = !state.isSaving) {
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
    isPlaying: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    isDragging: Boolean = false,
    /** The owner's handle for dragging the row; menu items do the same without a drag. */
    dragHandle: (@Composable () -> Unit)? = null,
) {
    val track = entry.track
    val colors = MaterialTheme.colorScheme
    // A row of the one card, until it is dragged out of it.
    val shape = if (isDragging) MaterialTheme.shapes.large else trackListShape(isFirst, isLast)
    Surface(
        shape = shape,
        color = if (isDragging) colors.surfaceVariant else colors.surface,
        shadowElevation = if (isDragging) 8.dp else 0.dp,
        border = if (isDragging) BorderStroke(1.dp, colors.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isDragging) Modifier else Modifier.clip(shape).trackListFrame(isFirst, isLast, colors.outlineVariant)),
    ) {
        if (!isFirst && !isDragging) HorizontalDivider(color = colors.outlineVariant)
        Row(
            Modifier
                .clickable(onClickLabel = stringResource(rowTapLabel(isCurrent)), onClick = onTap)
                .playingState(isCurrent, isPlaying)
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
            RowCover(track, isCurrent, isPlaying)
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) colors.primary else colors.onSurface,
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
            dragHandle?.invoke()
        }
    }
}
