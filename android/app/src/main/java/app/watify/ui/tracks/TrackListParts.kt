package app.watify.ui.tracks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.core.settings.ThemeChoice
import app.watify.data.playlists.PlaylistVisibility
import app.watify.data.tracks.Track
import app.watify.data.tracks.Visibility
import app.watify.player.queue.enqueue
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.PagedState
import app.watify.ui.common.PlayingMarker
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCountsCompact
import app.watify.ui.common.TrackCover
import app.watify.ui.common.VisibilityIcon
import app.watify.ui.common.WatIcons
import app.watify.ui.common.formatDuration
import app.watify.ui.common.trackMeta
import app.watify.ui.player.CurrentTrack
import app.watify.ui.player.LocalPlayerMessages
import app.watify.ui.player.PlayerViewModel
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.WatifyTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** Id of the signed-in user; null for a guest. */
val LocalUserId = staticCompositionLocalOf<String?> { null }

/** Opens the report dialog for a track; null without one (previews). */
val LocalTrackReport = staticCompositionLocalOf<((Track) -> Unit)?> { null }

/** How many rows before the end the next page starts loading. */
private const val LOAD_MORE_THRESHOLD = 5

private val CoverSize = 48.dp

/** As the cards: shapes.large, rounded-2xl on the web. */
private val ListRadius = 16.dp

/** The list is one rounded card: its first row rounds the top corners, its last the bottom ones. */
internal fun trackListShape(isFirst: Boolean, isLast: Boolean): Shape {
    val r = ListRadius
    return RoundedCornerShape(
        topStart = if (isFirst) r else 0.dp,
        topEnd = if (isFirst) r else 0.dp,
        bottomStart = if (isLast) r else 0.dp,
        bottomEnd = if (isLast) r else 0.dp,
    )
}

/**
 * The thin frame around that card, drawn by every row for its own part: the sides, and the rounded end
 * of the first and last one. Goes after the clip of [trackListShape], which cuts the rest.
 */
internal fun Modifier.trackListFrame(isFirst: Boolean, isLast: Boolean, color: Color): Modifier = drawWithContent {
    drawContent()
    val line = 1.dp.toPx()
    val r = ListRadius.toPx()
    val top = if (isFirst) line / 2 else -2 * r
    val bottom = size.height + if (isLast) -line / 2 else 2 * r
    drawRoundRect(
        color,
        topLeft = Offset(line / 2, top),
        size = Size(size.width - line, bottom - top),
        cornerRadius = CornerRadius(r - line / 2),
        style = Stroke(line),
    )
}

/** What a tap on a row does, for TalkBack. */
internal fun rowTapLabel(isCurrent: Boolean): Int =
    if (isCurrent) R.string.player_open_the_player else R.string.player_play

/** An entry of a row's menu; the enabled ones are accessibility actions of the row too. */
internal data class RowMenuItem(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val dividerBefore: Boolean = false,
    /** Drawn in the error colour. */
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The menu of a track in a list. An action without a handler is left out: adding to a playlist for
 * guests, the creator on their own profile, reporting an own track.
 */
@Composable
internal fun trackMenuItems(
    track: Track,
    onOpenTrack: (String) -> Unit,
    onEnqueue: ((Track) -> Unit)?,
    onAddToPlaylist: ((String) -> Unit)?,
    onOpenProfile: ((String) -> Unit)?,
    onReport: ((Track) -> Unit)? = LocalTrackReport.current,
): List<RowMenuItem> {
    val enqueuedMessage = stringResource(R.string.queue_enqueued)
    val showMessage = LocalPlayerMessages.current
    val ownId = LocalUserId.current
    return buildList {
        add(RowMenuItem(stringResource(R.string.track_list_open_track), Icons.Default.Info) { onOpenTrack(track.id) })
        if (onEnqueue != null) {
            add(
                RowMenuItem(stringResource(R.string.track_add_to_queue), WatIcons.QueueAdd) {
                    onEnqueue(track)
                    showMessage(enqueuedMessage)
                },
            )
        }
        if (onAddToPlaylist != null) {
            add(RowMenuItem(stringResource(R.string.navigation_add_to_playlist), WatIcons.Playlists) { onAddToPlaylist(track.id) })
        }
        if (onOpenProfile != null && track.ownerId.isNotEmpty()) {
            add(RowMenuItem(stringResource(R.string.track_list_creator_s_profile), Icons.Default.Person) { onOpenProfile(track.ownerId) })
        }
        if (onReport != null && track.ownerId != ownId) {
            add(RowMenuItem(stringResource(R.string.navigation_report), WatIcons.Report) { onReport(track) })
        }
    }
}

/** The enabled menu entries as accessibility actions. */
internal fun Modifier.rowCustomActions(items: List<RowMenuItem>): Modifier {
    val actions = items.filter { it.enabled }.map { item ->
        CustomAccessibilityAction(item.label) {
            item.onClick()
            true
        }
    }
    return if (actions.isEmpty()) this else semantics { customActions = actions }
}

/** The "⋮" button with its menu; nothing without [items]. */
@Composable
internal fun RowMoreMenu(title: String, items: List<RowMenuItem>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.track_list_more, title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                if (item.dividerBefore) HorizontalDivider()
                val tint = if (item.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                DropdownMenuItem(
                    text = { Text(item.label) },
                    leadingIcon = { Icon(item.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    enabled = item.enabled,
                    colors = MenuDefaults.itemColors(textColor = tint, leadingIconColor = tint),
                    onClick = {
                        expanded = false
                        item.onClick()
                    },
                )
            }
        }
    }
}

/**
 * One row of a track list: cover, title, creator, genre, tempo and length. The creator's name is a target of
 * its own when [onAuthorClick] is given. [isFirst] and [isLast] round the corners of the group, and
 * [isCurrent] marks the track that is in the player.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackListItem(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    onAuthorClick: ((String) -> Unit)? = null,
    isCurrent: Boolean = false,
    /** The current track plays; otherwise it is paused. */
    isPlaying: Boolean = false,
    menuItems: List<RowMenuItem> = emptyList(),
    isFirst: Boolean = true,
    isLast: Boolean = true,
    /** Shown in place of the genre and tempo, such as when the user played it. */
    detail: String? = null,
    /** Under the row, inside the same card. */
    footer: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = trackListShape(isFirst, isLast)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .trackListFrame(isFirst, isLast, colors.outlineVariant)
            .clickable(onClickLabel = onClickLabel, onClick = onClick)
            .playingState(isCurrent, isPlaying)
            .rowCustomActions(menuItems),
    ) {
        if (!isFirst) HorizontalDivider(color = colors.outlineVariant)
        Row(
            Modifier
                .heightIn(min = 64.dp)
                .padding(start = 12.dp, end = if (menuItems.isEmpty()) 12.dp else 0.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowCover(track, isCurrent, isPlaying)
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    AuthorName(track, onAuthorClick)
                    (detail ?: trackMeta(track))?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    TrackCountsCompact(track.plays, track.likes)
                    if (track.visibility == Visibility.Private) {
                        VisibilityIcon(PlaylistVisibility.Private, tint = colors.onSurfaceVariant)
                    }
                }
            }
            Text(
                track.durationSeconds?.let(::formatDuration).orEmpty(),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            RowMoreMenu(track.title, menuItems)
        }
        footer?.invoke()
    }
}

/** A track in a list: a tap plays the list from here, or opens the player when it already plays. */
@Composable
internal fun PlayableTrackRow(
    items: List<Track>,
    index: Int,
    player: PlayerViewModel?,
    current: CurrentTrack?,
    onOpenTrack: (String) -> Unit,
    /** null where every row has the same creator. */
    onOpenProfile: ((String) -> Unit)?,
    onAddToPlaylist: ((String) -> Unit)?,
    /** For the listen events (E4). */
    listenSource: String,
    detail: String? = null,
) {
    val track = items[index]
    val isCurrent = current?.id == track.id
    TrackListItem(
        track,
        onClick = {
            if (player != null) player.onRowTap(items, index, listenSource, openPlayer = onOpenTrack) else onOpenTrack(track.id)
        },
        onClickLabel = if (player != null) stringResource(rowTapLabel(isCurrent)) else null,
        onAuthorClick = onOpenProfile,
        isCurrent = isCurrent,
        isPlaying = isCurrent && current.isPlaying,
        menuItems = trackMenuItems(
            track,
            onOpenTrack,
            onEnqueue = player?.let { p -> { track -> p.enqueue(track, listenSource) } },
            onAddToPlaylist = onAddToPlaylist,
            onOpenProfile = onOpenProfile,
        ),
        isFirst = index == 0,
        isLast = index == items.lastIndex,
        detail = detail,
    )
}

/** Says whether the track in the player plays or is paused, for TalkBack. */
@Composable
internal fun Modifier.playingState(isCurrent: Boolean, isPlaying: Boolean): Modifier {
    val description = stringResource(if (isPlaying) R.string.track_list_playing else R.string.track_list_paused)
    return if (isCurrent) semantics { stateDescription = description } else this
}

/** The cover, with a veil and a sign on the track that is in the player. */
@Composable
internal fun RowCover(track: Track, isCurrent: Boolean, isPlaying: Boolean) {
    Box(Modifier.size(CoverSize).clip(MaterialTheme.shapes.small)) {
        TrackCover(track.id, track.coverSmallUrl, Modifier.matchParentSize(), version = track.coverVersion)
        if (isCurrent) PlayingMarker(isPlaying, Modifier.matchParentSize())
    }
}

/** The creator's name; empty while it is not known (T1). */
@Composable
private fun AuthorName(track: Track, onAuthorClick: ((String) -> Unit)?, modifier: Modifier = Modifier) {
    val clickable = onAuthorClick != null && track.ownerId.isNotEmpty()
    val label = stringResource(R.string.track_profile, track.authorName)
    Text(
        track.authorName,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        // Web: UserLink text-ink-700 / dark:text-ink-300.
        color = MaterialTheme.colorScheme.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (clickable) {
            modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClickLabel = label, role = Role.Button) { onAuthorClick?.invoke(track.ownerId) }
                .semantics { contentDescription = label }
                .padding(vertical = 4.dp, horizontal = 2.dp)
        } else {
            modifier.padding(vertical = 4.dp)
        },
    )
}

/** Loads the next page when the user gets near the end of the list. */
@Composable
internal fun LoadMoreEffect(listState: LazyListState, state: PagedState<*>, onLoadMore: () -> Unit) {
    val current by rememberUpdatedState(state)
    val loadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            // With the number of items, so the check runs again after a page was added.
            (lastVisible >= info.totalItemsCount - 1 - LOAD_MORE_THRESHOLD) to info.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (nearEnd, _) ->
                // After a failure only the button tries again.
                if (nearEnd && current.loadMoreError == null) loadMore()
            }
    }
}

/** The end of a list: loading the next page, or why that failed. */
@Composable
internal fun ListFooter(state: PagedState<*>, onRetry: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        when {
            state.isLoadingMore -> CircularProgressIndicator()
            state.loadMoreError != null -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ErrorMessage(state.loadMoreError)
                SecondaryButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
            }
        }
    }
}

/** Shows [flash] once. The snackbar lives in the scope of the screen, so clearing the key does not stop it. */
@Composable
internal fun FlashSnackbarEffect(host: SnackbarHostState, flash: String?, onFlashShown: () -> Unit) {
    val scope = rememberCoroutineScope()
    val shown by rememberUpdatedState(onFlashShown)
    LaunchedEffect(flash) {
        if (flash != null) {
            scope.launch { host.showSnackbar(flash) }
            shown()
        }
    }
}

// --- Previews ---

private val previewTracks = listOf(
    Track(
        id = "00000000-0000-0000-0000-000000000000", title = "Night studio", authorName = "Ala Kowalska",
        durationSeconds = 214.0, createdAtMillis = 1_764_000_000_000, ownerId = "u1",
        genre = "Electronic", style = "House", bpm = 124.0,
    ),
    Track(
        id = "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f", title = "VU lamps, a rehearsal with a very long title",
        authorName = "Jan", durationSeconds = 3725.0, createdAtMillis = 1_763_900_000_000, ownerId = "u2",
        visibility = Visibility.Private, genre = "Jazz", bpm = 92.5,
    ),
    Track(
        id = "d8e1f0a2-5c6b-4f7e-8a9d-0b1c2d3e4f50", title = "Tape noise", authorName = "Zażółć Gęślą",
        durationSeconds = 59.0, createdAtMillis = 1_763_800_000_000, ownerId = "u3",
    ),
    Track(id = "r1", title = "Demo", durationSeconds = null, createdAtMillis = 1_763_700_000_000, ownerId = "u4"),
)

@Composable
internal fun TrackListPreviewContent(currentIndex: Int? = null, isPlaying: Boolean = true) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(16.dp)) {
            previewTracks.forEachIndexed { i, track ->
                val isCurrent = i == currentIndex
                TrackListItem(
                    track,
                    onClick = {},
                    onClickLabel = stringResource(rowTapLabel(isCurrent)),
                    onAuthorClick = {},
                    isCurrent = isCurrent,
                    isPlaying = isCurrent && isPlaying,
                    menuItems = trackMenuItems(track, {}, onEnqueue = {}, onAddToPlaylist = {}, onOpenProfile = {}),
                    isFirst = i == 0,
                    isLast = i == previewTracks.lastIndex,
                )
            }
        }
    }
}

@Preview(name = "List, light", widthDp = 360)
@Composable
private fun TrackListLightPreview() {
    WatifyTheme(ThemeChoice.Light) { TrackListPreviewContent(currentIndex = 1) }
}

@Preview(name = "List, dark", widthDp = 360)
@Composable
private fun TrackListDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { TrackListPreviewContent(currentIndex = 1) }
}
