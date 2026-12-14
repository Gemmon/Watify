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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import app.watify.core.settings.ThemeChoice
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.ui.common.Cover
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatIcons
import app.watify.ui.common.formatDuration
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.WatifyTheme

/**
 * U2 — arkusz kolejki (jak `QueuePanel` w webie): „Teraz gra”, „Następne w kolejce”, „Odtworzone”; przy pozycji
 * odtwórz (skok), W górę / W dół, Usuń; „Wyczyść kolejkę (n)” przy ręcznie dodanych.
 */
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

/** Bezstanowa treść arkusza (też do podglądu). */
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
                    "Kolejka",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() },
                )
                if (total > 0) {
                    Text(
                        queueCountLabel(total),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (sections.manualCount > 0) {
                SecondaryButton(
                    onClick = onClearManual,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    modifier = Modifier.semantics {
                        contentDescription = "Wyczyść kolejkę (${sections.manualCount}) — usuwa ręcznie dodane, które jeszcze nie grały"
                    },
                ) { Text("Wyczyść kolejkę (${sections.manualCount})") }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Zamknij kolejkę")
            }
        }
        if (total == 0) {
            Text(
                "Kolejka jest pusta. Wybierz coś do posłuchania na liście nagrań.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
            )
        } else {
            val firstUpcoming = sections.upcoming.firstOrNull()?.index
            val lastUpcoming = sections.upcoming.lastOrNull()?.index
            val row: @Composable (QueueRow) -> Unit = { r ->
                val isCurrent = r.index == sections.current?.index
                // PV5'/PV5a/PV7: przyciski tylko przy nadchodzących; bieżący i historia bez nich.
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
            LazyColumn(contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                sections.current?.let { current -> section("Teraz gra", listOf(current), row) }
                if (sections.upcoming.isNotEmpty()) {
                    section("Następne w kolejce", sections.upcoming, row)
                } else {
                    item(key = "upcoming-empty") {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            SectionTitle("Następne w kolejce")
                            Text("Nic więcej nie czeka.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (sections.played.isNotEmpty()) section("Odtworzone", sections.played, row)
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
            Cover(track.id, Modifier.matchParentSize())
            Box(
                Modifier
                    .matchParentSize()
                    .background(Ink950.copy(alpha = if (isCurrent) 0.45f else 0.25f))
                    .clickable(role = Role.Button, onClick = onPlay)
                    .semantics { contentDescription = if (isPlaying) "Wstrzymaj ${track.title}" else "Odtwórz ${track.title}" },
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
                // Tytuł działa jak okładka: odtwarza tę pozycję (bieżąca — Play/Pauza).
                .clickable(
                    onClickLabel = if (isCurrent) (if (isPlaying) "Wstrzymaj" else "Odtwórz") else "Odtwórz",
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
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "W górę: ${track.title}")
            }
            IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "W dół: ${track.title}")
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Close, contentDescription = "Usuń z kolejki: ${track.title}")
            }
        }
    }
}

/** Znaczek „Dodane” (ręcznie do kolejki) — TalkBack czyta pełny opis. */
@Composable
private fun ManualBadge() {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clearAndSetSemantics { contentDescription = "Dodane ręcznie do kolejki" },
    ) {
        Text(
            "DODANE",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

/** „1 pozycja”, „3 pozycje”, „5 pozycji” (jak `queueCountLabel` w webie). */
internal fun queueCountLabel(n: Int): String {
    if (n == 1) return "1 pozycja"
    val last = n % 10
    val lastTwo = n % 100
    return if (last in 2..4 && (lastTwo < 12 || lastTwo > 14)) "$n pozycje" else "$n pozycji"
}

// --- Podgląd ---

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

@Preview(name = "Kolejka — jasny", widthDp = 360)
@Composable
private fun QueueSheetLightPreview() {
    WatifyTheme(ThemeChoice.Light) { QueueSheetPreviewContent() }
}

@Preview(name = "Kolejka — ciemny", widthDp = 360)
@Composable
private fun QueueSheetDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { QueueSheetPreviewContent(previewPlayerState.copy(status = PlaybackStatus.Paused)) }
}

@Preview(name = "Kolejka pusta — jasny", widthDp = 360)
@Composable
private fun QueueSheetEmptyPreview() {
    WatifyTheme(ThemeChoice.Light) { QueueSheetPreviewContent(PlayerUiState()) }
}
