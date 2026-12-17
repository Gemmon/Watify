package app.watify.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import app.watify.core.settings.ThemeChoice
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.ui.player.MiniPlayerPreviewContent
import app.watify.ui.player.QueueSectionPreviewContent
import app.watify.ui.player.previewPlayerState
import app.watify.ui.track.PlaybackUi
import app.watify.ui.track.TrackPreviewContent
import app.watify.ui.track.previewPlaying
import app.watify.ui.theme.WatifyTheme

// The player bar, the queue and the full player, also on small screens.

@PreviewTest
@Preview(name = "light", widthDp = 360)
@Composable
fun MiniPlayerLight() = WatifyTheme(ThemeChoice.Light) { MiniPlayerPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun MiniPlayerDark() = WatifyTheme(ThemeChoice.Dark) {
    MiniPlayerPreviewContent(previewPlayerState.copy(status = PlaybackStatus.Paused))
}

@PreviewTest
@Preview(name = "light", widthDp = 360)
@Composable
fun QueueSectionLight() = WatifyTheme(ThemeChoice.Light) { QueueSectionPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun QueueSectionDark() = WatifyTheme(ThemeChoice.Dark) { QueueSectionPreviewContent() }

@PreviewTest
@Preview(name = "empty", widthDp = 360)
@Composable
fun QueueSectionEmpty() = WatifyTheme(ThemeChoice.Light) { QueueSectionPreviewContent(PlayerUiState()) }

@PreviewTest
@Preview(name = "light", widthDp = 411, heightDp = 891)
@Composable
fun FullPlayerLight() = WatifyTheme(ThemeChoice.Light) { TrackPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "dark", widthDp = 411, heightDp = 891)
@Composable
fun FullPlayerDark() = WatifyTheme(ThemeChoice.Dark) { TrackPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "small", widthDp = 360, heightDp = 640)
@Composable
fun FullPlayerSmall() = WatifyTheme(ThemeChoice.Light) {
    TrackPreviewContent(PlaybackUi(durationMs = 214_000), liked = false)
}

@PreviewTest
@Preview(name = "lg-m250", widthDp = 360, heightDp = 568)
@Composable
fun FullPlayerLgM250() = WatifyTheme(ThemeChoice.Dark) { TrackPreviewContent(previewPlaying) }
