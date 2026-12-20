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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.ui.common.QueueCover
import app.watify.ui.common.WatIcons
import app.watify.ui.common.describePane
import app.watify.ui.common.formatDuration
import app.watify.ui.social.LikeToggle
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.theme.action
import app.watify.ui.theme.onAction

/**
 * The bar with the current track under every screen except the player, while the queue has tracks. Its
 * background goes under the navigation bar of the system, its content stays above it. Swiping it sideways
 * changes the track, swiping it up opens the player (P7).
 */
@Composable
fun MiniPlayer(
    state: PlayerUiState,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenTrack: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** The heart of the current track (D-086); the queue is on the player screen. */
    like: @Composable () -> Unit = {},
) {
    // Without a current track it shows the one that Play would start with.
    val track = state.current ?: state.queue.items.firstOrNull() ?: return
    val colors = MaterialTheme.colorScheme
    val canPrevious = state.current != null
    val swipe = rememberTrackSwipeState(track.uid, canPrevious, state.hasNext, onPrevious, onNext)
    val previousLabel = stringResource(R.string.track_previous)
    val nextLabel = stringResource(R.string.player_next)
    // The swipes for TalkBack.
    val swipeActions = listOfNotNull(
        CustomAccessibilityAction(previousLabel) { onPrevious(); true }.takeIf { canPrevious },
        CustomAccessibilityAction(nextLabel) { onNext(); true }.takeIf { state.hasNext },
    )
    Surface(
        color = colors.surface,
        modifier = modifier
            .fillMaxWidth()
            .describePane(stringResource(R.string.player_now_playing)),
    ) {
        // A tap anywhere but the buttons opens the player; for TalkBack the bar is one node with that action.
        Column(
            Modifier
                .trackSwipeArea(swipe)
                .openOnSwipeUp { onOpenTrack(track.id) }
                .semantics { customActions = swipeActions }
                .clickable(onClickLabel = stringResource(R.string.player_open_the_player), role = Role.Button) { onOpenTrack(track.id) }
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
                        .clipToBounds()
                        .trackSwipeContent(swipe)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QueueCover(track.id, Modifier.size(40.dp).clip(MaterialTheme.shapes.small))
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
                like()
                SmallPlayPauseButton(state, onPlayPause)
                IconButton(onClick = onNext, enabled = state.hasNext) {
                    Icon(WatIcons.Next, contentDescription = nextLabel, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Play or pause: 40 dp to see, 48 dp to touch. */
@Composable
internal fun SmallPlayPauseButton(state: PlayerUiState, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val loading = state.isPreparing || state.status == PlaybackStatus.Buffering
    val action = stringResource(if (state.isActive) R.string.player_pause else R.string.player_play)
    val loadingDescription = stringResource(R.string.player_loading)
    Box(contentAlignment = Alignment.Center) {
        FilledIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.action, contentColor = colors.onAction),
            shape = CircleShape,
            modifier = Modifier.semantics {
                contentDescription = action
                if (loading) stateDescription = loadingDescription
            },
        ) {
            Icon(if (state.isActive) WatIcons.Pause else WatIcons.Play, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        if (loading) {
            CircularProgressIndicator(
                Modifier.size(40.dp),
                color = colors.onAction.copy(alpha = 0.6f),
                strokeWidth = 2.dp,
                trackColor = Color.Transparent,
            )
        }
    }
}

/** A thin line, not for seeking: the player screen has the real one. */
@Composable
private fun Progress(state: PlayerUiState, track: QueueTrack) {
    val scheme = MaterialTheme.colorScheme
    val total = state.durationMs ?: track.durationSeconds?.let { (it * 1000).toLong() } ?: 0L
    val fraction = if (total > 0) (state.positionMs.toFloat() / total).coerceIn(0f, 1f) else 0f
    val description = stringResource(R.string.player_position, formatDuration(state.positionMs / 1000.0), formatDuration(total / 1000.0))
    Box(
        Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(scheme.outlineVariant)
            .clearAndSetSemantics {
                stateDescription = description
            },
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(scheme.primary))
    }
}

// --- Previews ---

internal val previewQueue = listOf(
    QueueTrack("q1", "00000000-0000-0000-0000-000000000000", "Night studio", "u1", "Ala Kowalska", 214.0),
    QueueTrack("q2", "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f", "VU lamps, a rehearsal with a very long title", "u2", "Jan", 3725.0),
    QueueTrack("q3", "d8e1f0a2-5c6b-4f7e-8a9d-0b1c2d3e4f50", "Tape noise", "u3", "Zażółć Gęślą", 59.0),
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
            MiniPlayer(
                state,
                onPlayPause = {},
                onPrevious = {},
                onNext = {},
                onOpenTrack = {},
                like = { LikeToggle(liked = true, enabled = true, onToggle = {}) },
            )
        }
    }
}

@Preview(name = "Mini player, light", widthDp = 360)
@Composable
private fun MiniPlayerLightPreview() {
    WatifyTheme(ThemeChoice.Light) { MiniPlayerPreviewContent() }
}

@Preview(name = "Mini player, dark", widthDp = 360)
@Composable
private fun MiniPlayerDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { MiniPlayerPreviewContent(previewPlayerState.copy(status = PlaybackStatus.Paused)) }
}
