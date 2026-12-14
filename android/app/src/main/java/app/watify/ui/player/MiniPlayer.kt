package app.watify.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.watify.core.settings.ThemeChoice
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.ui.common.Cover
import app.watify.ui.common.WatIcons
import app.watify.ui.common.formatDuration
import app.watify.ui.theme.Accent400
import app.watify.ui.theme.Ink200
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.theme.isDark

/**
 * U1 — mini-odtwarzacz przy dolnej krawędzi (jak `MiniPlayerBar` w webie): cienki pasek postępu, okładka,
 * tytuł i twórca (dotknięcie paska → pełnoekranowy odtwarzacz), „Kolejka”, Play/Pauza, Następne. Rysowany raz, w korzeniu `WatifyNavHost`,
 * tylko przy niepustej kolejce. Tło sięga pod pasek nawigacji systemu; treść jest nad nim
 * (`WindowInsets.navigationBars`).
 */
@Composable
fun MiniPlayer(
    state: PlayerUiState,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenRecording: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Bez bieżącego (index = -1) pokazujemy utwór, od którego zacznie Play (EN10).
    val track = state.current ?: state.queue.items.firstOrNull() ?: return
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surface,
        modifier = modifier
            .fillMaxWidth()
            .semantics { paneTitle = "Teraz gra" },
    ) {
        // Etap 7: dotknięcie dowolnego miejsca poza przyciskami otwiera pełnoekranowy odtwarzacz; dla TalkBack
        // cały pasek to jeden węzeł z akcją „Otwórz odtwarzacz” (przyciski zostają osobnymi celami).
        Column(
            Modifier
                .clickable(onClickLabel = "Otwórz odtwarzacz", role = Role.Button) { onOpenRecording(track.id) }
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            HorizontalDivider(color = colors.outlineVariant)
            Progress(state, track)
            Row(
                Modifier.heightIn(min = 64.dp).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Cover(track.id, Modifier.size(40.dp).clip(MaterialTheme.shapes.small))
                    Column(
                        Modifier
                            .weight(1f)
                            .semantics(mergeDescendants = true) {},
                    ) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            track.ownerName,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onOpenQueue) {
                    Icon(WatIcons.Queue, contentDescription = "Kolejka", tint = colors.onSurfaceVariant)
                }
                SmallPlayPauseButton(state, onPlayPause)
                IconButton(onClick = onNext, enabled = state.hasNext) {
                    Icon(WatIcons.Next, contentDescription = "Następne", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Okrągły Play/Pauza 40 dp (cel dotyku 48 dp): bg-accent-400, ikona ink-950; Pauza ⇔ `isActive`. */
@Composable
internal fun SmallPlayPauseButton(state: PlayerUiState, onClick: () -> Unit) {
    val loading = state.isPreparing || state.status == PlaybackStatus.Buffering
    Box(contentAlignment = Alignment.Center) {
        FilledIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Accent400, contentColor = Ink950),
            shape = CircleShape,
            modifier = Modifier.semantics {
                contentDescription = if (state.isActive) "Pauza" else "Odtwórz"
                if (loading) stateDescription = "Wczytywanie"
            },
        ) {
            Icon(if (state.isActive) WatIcons.Pause else WatIcons.Play, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        if (loading) {
            CircularProgressIndicator(
                Modifier.size(40.dp),
                color = Ink950.copy(alpha = 0.6f),
                strokeWidth = 2.dp,
                trackColor = Color.Transparent,
            )
        }
    }
}

/** Cienki, nieinteraktywny pasek postępu (jak w webie: dekoracja, czas czyta ekran nagrania). */
@Composable
private fun Progress(state: PlayerUiState, track: QueueTrack) {
    val scheme = MaterialTheme.colorScheme
    val total = state.durationMs ?: track.durationSeconds?.let { (it * 1000).toLong() } ?: 0L
    val fraction = if (total > 0) (state.positionMs.toFloat() / total).coerceIn(0f, 1f) else 0f
    val trackColor = if (scheme.isDark) Color.White.copy(alpha = 0.10f) else Ink200
    Box(
        Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(trackColor)
            .clearAndSetSemantics {
                stateDescription = "${formatDuration(state.positionMs / 1000.0)} z ${formatDuration(total / 1000.0)}"
            },
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(scheme.primary))
    }
}

// --- Podgląd ---

internal val previewQueue = listOf(
    QueueTrack("q1", "00000000-0000-0000-0000-000000000000", "Nocne studio", "u1", "Ala Kowalska", 214.0),
    QueueTrack("q2", "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f", "Lampy VU — próba z bardzo długim tytułem", "u2", "Jan", 3725.0),
    QueueTrack("q3", "d8e1f0a2-5c6b-4f7e-8a9d-0b1c2d3e4f50", "Szum taśmy", "u3", "Zażółć Gęślą", 59.0),
    QueueTrack("q4", "r1", "Demo", "u4", "Ola", 128.0),
)

internal val previewPlayerState = PlayerUiState(
    queue = QueueState(previewQueue, 1),
    manual = setOf("q3"),
    status = PlaybackStatus.Playing,
    positionMs = 1_200_000,
    durationMs = 3_725_000,
)

@Composable
internal fun MiniPlayerPreviewContent(state: PlayerUiState = previewPlayerState) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            Box(Modifier.fillMaxWidth().height(48.dp))
            MiniPlayer(state, onPlayPause = {}, onNext = {}, onOpenQueue = {}, onOpenRecording = {})
        }
    }
}

@Preview(name = "Mini-odtwarzacz — jasny", widthDp = 360)
@Composable
private fun MiniPlayerLightPreview() {
    WatifyTheme(ThemeChoice.Light) { MiniPlayerPreviewContent() }
}

@Preview(name = "Mini-odtwarzacz — ciemny", widthDp = 360)
@Composable
private fun MiniPlayerDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { MiniPlayerPreviewContent(previewPlayerState.copy(status = PlaybackStatus.Paused)) }
}
