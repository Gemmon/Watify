package app.watify.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.core.settings.ThemeChoice
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.ui.common.QueueCover
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.common.describe
import app.watify.ui.common.formatDuration
import app.watify.ui.common.tracksLabel
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.RowMoreMenu
import app.watify.ui.tracks.rowCustomActions
import sh.calvin.reorderable.ReorderableColumn

/** Upcoming tracks shown before "Show all": a long playlist must not push the comments out of reach. */
internal const val UPCOMING_SHOWN = 10

/**
 * The queue on the player screen, under the details (D-086): what plays now, what comes next and what
 * has played, with jumping, moving and removing. Hidden while the queue is empty.
 */
@Composable
fun QueueSection(player: PlayerViewModel, modifier: Modifier = Modifier) {
    val sections by player.sections.collectAsStateWithLifecycle()
    // Not the whole state: its position would redraw the section twice a second, also during a drag.
    val state = player.state.collectAsStateWithLifecycle()
    val total by remember { derivedStateOf { state.value.queue.items.size } }
    val isActive by remember { derivedStateOf { state.value.isActive } }
    if (total == 0) return
    QueueSectionContent(
        sections = sections,
        total = total,
        isActive = isActive,
        onPlayPause = player::togglePlayPause,
        onJumpTo = player::jumpTo,
        onMoveUp = player::moveUp,
        onMoveDown = player::moveDown,
        onMoveTo = player::moveTo,
        onRemove = player::removeAt,
        onClearManual = player::clearManual,
        modifier = modifier,
    )
}

/** The section without its state, also for previews. */
@Composable
internal fun QueueSectionContent(
    sections: QueueSections,
    total: Int,
    isActive: Boolean,
    onPlayPause: () -> Unit,
    onJumpTo: (Int) -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    /** A drag: the uid of the moved track and of the one whose place it takes. */
    onMoveTo: (String, String) -> Unit,
    onRemove: (Int) -> Unit,
    onClearManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var showAll by rememberSaveable { mutableStateOf(false) }
    var showPlayed by rememberSaveable { mutableStateOf(false) }
    WatCard(modifier, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.queue_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    tracksLabel(total),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                    color = colors.onSurfaceVariant,
                )
            }
            if (sections.manualCount > 0) {
                SecondaryButton(
                    onClick = onClearManual,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    modifier = Modifier.describe(stringResource(R.string.queue_clear_description, sections.manualCount)),
                ) { Text(stringResource(R.string.queue_clear, sections.manualCount)) }
            }
        }
        sections.current?.let { current ->
            SectionTitle(stringResource(R.string.player_now_playing), SectionTitlePadding)
            key(current.track.uid) {
                QueueRowItem(current, isCurrent = true, isPlaying = isActive, onPlay = onPlayPause)
            }
        }
        SectionTitle(stringResource(R.string.queue_next_in_the_queue), SectionTitlePadding)
        if (sections.upcoming.isEmpty()) {
            Text(
                stringResource(R.string.queue_nothing_else_is_waiting),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        } else {
            val shown = if (showAll) sections.upcoming else sections.upcoming.take(UPCOMING_SHOWN)
            val first = sections.upcoming.first().index
            val last = sections.upcoming.last().index
            // Only upcoming tracks can be moved or removed, the same way as in a playlist (D-092).
            ReorderableColumn(
                list = shown,
                onSettle = { from, to -> onMoveTo(shown[from].track.uid, shown[to].track.uid) },
                modifier = Modifier.fillMaxWidth(),
            ) { _, r, isDragging ->
                key(r.track.uid) {
                    ReorderableItem {
                        QueueRowItem(
                            row = r,
                            isCurrent = false,
                            isPlaying = false,
                            onPlay = { onJumpTo(r.index) },
                            menuItems = listOf(
                                RowMenuItem(stringResource(R.string.playlist_move_up), Icons.Filled.KeyboardArrowUp, enabled = r.index > first) { onMoveUp(r.index) },
                                RowMenuItem(stringResource(R.string.playlist_move_down), Icons.Filled.KeyboardArrowDown, enabled = r.index < last) { onMoveDown(r.index) },
                                RowMenuItem(stringResource(R.string.queue_remove_from_queue), Icons.Filled.Close) { onRemove(r.index) },
                            ),
                            isDragging = isDragging,
                            dragHandle = if (shown.size > 1) {
                                {
                                    IconButton(onClick = {}, modifier = Modifier.draggableHandle()) {
                                        Icon(WatIcons.Grip, contentDescription = stringResource(R.string.playlist_drag_track, r.track.title))
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
            val hidden = sections.upcoming.size - UPCOMING_SHOWN
            if (hidden > 0) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) stringResource(R.string.queue_show_fewer) else stringResource(R.string.queue_show_all, sections.upcoming.size))
                }
            }
        }
        if (sections.played.isNotEmpty()) {
            TextButton(onClick = { showPlayed = !showPlayed }) {
                Text(if (showPlayed) stringResource(R.string.queue_hide_played) else stringResource(R.string.queue_show_played, sections.played.size))
            }
            if (showPlayed) {
                sections.played.forEach { r ->
                    key(r.track.uid) {
                        QueueRowItem(r, isCurrent = false, isPlaying = false, onPlay = { onJumpTo(r.index) })
                    }
                }
            }
        }
    }
}

private val SectionTitlePadding = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp)

@Composable
private fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun QueueRowItem(
    row: QueueRow,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    menuItems: List<RowMenuItem> = emptyList(),
    isDragging: Boolean = false,
    /** For dragging the row; the menu does the same without a drag. */
    dragHandle: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val track = row.track
    Row(
        Modifier
            .fillMaxWidth()
            // Lifted out of the list like a dragged row of a playlist.
            .then(
                if (isDragging) {
                    Modifier
                        .shadow(8.dp, MaterialTheme.shapes.medium)
                        .border(1.dp, colors.primary, MaterialTheme.shapes.medium)
                } else {
                    Modifier
                },
            )
            .clip(MaterialTheme.shapes.medium)
            .background(
                when {
                    isDragging -> colors.surfaceVariant
                    isCurrent -> colors.primary.copy(alpha = 0.08f)
                    else -> Color.Transparent
                },
            )
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
            QueueCover(track.id, Modifier.matchParentSize())
            Box(
                Modifier
                    .matchParentSize()
                    .background(Ink950.copy(alpha = if (isCurrent) 0.45f else 0.25f))
                    .clickable(role = Role.Button, onClick = onPlay)
                    .describe(stringResource(if (isPlaying) R.string.queue_pause_track else R.string.queue_play_track, track.title)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (isPlaying) WatIcons.Pause else WatIcons.Play,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(
            Modifier
                .weight(1f)
                .clip(MaterialTheme.shapes.small)
                .clickable(
                    onClickLabel = stringResource(if (isCurrent && isPlaying) R.string.player_pause else R.string.player_play),
                    role = Role.Button,
                    onClick = onPlay,
                )
                .rowCustomActions(menuItems)
                .padding(vertical = 4.dp),
        ) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isCurrent) colors.primary else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (row.isManual) ManualBadge()
                Text(
                    track.ownerName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                track.durationSeconds?.let {
                    Text(
                        formatDuration(it),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        // One group: the spacing of the row would push the two buttons apart.
        if (menuItems.isNotEmpty()) {
            Row {
                RowMoreMenu(track.title, menuItems)
                dragHandle?.invoke()
            }
        }
    }
}


@Composable
private fun ManualBadge() {
    val addedDescription = stringResource(R.string.queue_added_by_you)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clearAndSetSemantics { contentDescription = addedDescription },
    ) {
        Text(
            stringResource(R.string.queue_added),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

// --- Previews ---

@Composable
internal fun QueueSectionPreviewContent(state: PlayerUiState = previewPlayerState) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Box(Modifier.padding(16.dp)) {
            QueueSectionContent(
                sections = queueSections(state),
                total = state.queue.items.size,
                isActive = state.isActive,
                onPlayPause = {}, onJumpTo = {}, onMoveUp = {}, onMoveDown = {}, onMoveTo = { _, _ -> }, onRemove = {},
                onClearManual = {},
            )
        }
    }
}

@Preview(name = "Queue, light", widthDp = 360)
@Composable
private fun QueueSectionLightPreview() {
    WatifyTheme(ThemeChoice.Light) { QueueSectionPreviewContent() }
}

@Preview(name = "Queue, dark", widthDp = 360)
@Composable
private fun QueueSectionDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { QueueSectionPreviewContent(previewPlayerState.copy(status = PlaybackStatus.Paused)) }
}
