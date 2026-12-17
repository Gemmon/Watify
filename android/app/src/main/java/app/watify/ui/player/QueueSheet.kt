package app.watify.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
import app.watify.player.queue.clearManual
import app.watify.player.queue.removeAt
import app.watify.ui.common.QueueCover
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatIcons
import app.watify.ui.common.describe
import app.watify.ui.common.formatDuration
import app.watify.ui.common.tracksLabel
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.WatifyTheme

/** The queue: what plays now, what comes next and what has played, with jumping, moving and removing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    player: PlayerViewModel,
    onDismiss: () -> Unit,
) {
    val sections by player.sections.collectAsStateWithLifecycle()
    val state by player.state.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        QueueSheetContent(
            sections = sections,
            total = state.queue.items.size,
            isActive = state.isActive,
            onClose = onDismiss,
            onPlayPause = player::togglePlayPause,
            onJumpTo = player::jumpTo,
            onMoveUp = player::moveUp,
            onMoveDown = player::moveDown,
            onRemove = player::removeAt,
            onClearManual = player::clearManual,
        )
    }
}

/** The sheet without its state, also for previews. */
@Composable
internal fun QueueSheetContent(
    sections: QueueSections,
    total: Int,
    isActive: Boolean,
    onClose: () -> Unit,
    onPlayPause: () -> Unit,
    onJumpTo: (Int) -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClearManual: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.queue_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() },
                )
                if (total > 0) {
                    Text(
                        tracksLabel(total),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (sections.manualCount > 0) {
                SecondaryButton(
                    onClick = onClearManual,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    modifier = Modifier.describe(stringResource(R.string.queue_clear_description, sections.manualCount)),
                ) { Text(stringResource(R.string.queue_clear, sections.manualCount)) }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.queue_close_the_queue))
            }
        }
        if (total == 0) {
            Text(
                stringResource(R.string.queue_the_queue_is_empty_pick),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
            )
        } else {
            val firstUpcoming = sections.upcoming.firstOrNull()?.index
            val lastUpcoming = sections.upcoming.lastOrNull()?.index
            val row: @Composable (QueueRow) -> Unit = { r ->
                val isCurrent = r.index == sections.current?.index
                // Only upcoming tracks can be moved or removed.
                val upcoming = sections.upcoming.any { it.index == r.index }
                QueueRowItem(
                    row = r,
                    isCurrent = isCurrent,
                    isPlaying = isCurrent && isActive,
                    onPlay = { if (isCurrent) onPlayPause() else onJumpTo(r.index) },
                    editable = upcoming,
                    canMoveUp = upcoming && r.index != firstUpcoming,
                    canMoveDown = upcoming && r.index != lastUpcoming,
                    onMoveUp = { onMoveUp(r.index) },
                    onMoveDown = { onMoveDown(r.index) },
                    onRemove = { onRemove(r.index) },
                )
            }
            val nowPlaying = stringResource(R.string.player_now_playing)
            val nextInQueue = stringResource(R.string.queue_next_in_the_queue)
            val played = stringResource(R.string.queue_played)
            LazyColumn(contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                sections.current?.let { current -> section(nowPlaying, listOf(current), row) }
                if (sections.upcoming.isNotEmpty()) {
                    section(nextInQueue, sections.upcoming, row)
                } else {
                    item(key = "upcoming-empty") {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            SectionTitle(stringResource(R.string.queue_next_in_the_queue))
                            Text(stringResource(R.string.queue_nothing_else_is_waiting), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (sections.played.isNotEmpty()) section(played, sections.played, row)
            }
        }
    }
}

private fun LazyListScope.section(title: String, rows: List<QueueRow>, row: @Composable (QueueRow) -> Unit) {
    item(key = "title-$title") { SectionTitle(title, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp)) }
    items(rows, key = { it.track.uid }) { row(it) }
}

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
    editable: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val track = row.track
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(if (isCurrent) colors.primary.copy(alpha = 0.08f) else Color.Transparent)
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
                .padding(vertical = 4.dp),
        ) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isCurrent) colors.tertiary else colors.onSurface,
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
        if (editable) {
            IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.queue_move_up, track.title))
            }
            IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.queue_move_down, track.title))
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.queue_remove_from_the_queue, track.title))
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
internal fun QueueSheetPreviewContent(state: PlayerUiState = previewPlayerState) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        QueueSheetContent(
            sections = queueSections(state),
            total = state.queue.items.size,
            isActive = state.isActive,
            onClose = {}, onPlayPause = {}, onJumpTo = {}, onMoveUp = {}, onMoveDown = {}, onRemove = {},
            onClearManual = {},
        )
    }
}

@Preview(name = "Queue, light", widthDp = 360)
@Composable
private fun QueueSheetLightPreview() {
    WatifyTheme(ThemeChoice.Light) { QueueSheetPreviewContent() }
}

@Preview(name = "Queue, dark", widthDp = 360)
@Composable
private fun QueueSheetDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { QueueSheetPreviewContent(previewPlayerState.copy(status = PlaybackStatus.Paused)) }
}

@Preview(name = "Empty queue, light", widthDp = 360)
@Composable
private fun QueueSheetEmptyPreview() {
    WatifyTheme(ThemeChoice.Light) { QueueSheetPreviewContent(PlayerUiState()) }
}
