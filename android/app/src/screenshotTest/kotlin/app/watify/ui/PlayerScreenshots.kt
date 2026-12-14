package app.watify.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import app.watify.core.settings.ThemeChoice
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.ui.player.MiniPlayerPreviewContent
import app.watify.ui.player.QueueSheetPreviewContent
import app.watify.ui.player.previewPlayerState
import app.watify.ui.recording.PlaybackUi
import app.watify.ui.recording.RecordingPreviewContent
import app.watify.ui.recording.previewPlaying
import app.watify.ui.theme.WatifyTheme

// Zrzuty interfejsu odtwarzacza (U, runda 2): mini-odtwarzacz i arkusz kolejki, jasny i ciemny.
// Etap 7 (S): pełnoekranowy odtwarzacz — typowy telefon, mały ekran 360×640 i LG-M250 bez pasków systemu (360×568).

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
fun QueueSheetLight() = WatifyTheme(ThemeChoice.Light) { QueueSheetPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun QueueSheetDark() = WatifyTheme(ThemeChoice.Dark) { QueueSheetPreviewContent() }

@PreviewTest
@Preview(name = "empty", widthDp = 360)
@Composable
fun QueueSheetEmpty() = WatifyTheme(ThemeChoice.Light) { QueueSheetPreviewContent(PlayerUiState()) }

@PreviewTest
@Preview(name = "light", widthDp = 411, heightDp = 891)
@Composable
fun FullPlayerLight() = WatifyTheme(ThemeChoice.Light) { RecordingPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "dark", widthDp = 411, heightDp = 891)
@Composable
fun FullPlayerDark() = WatifyTheme(ThemeChoice.Dark) { RecordingPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "small", widthDp = 360, heightDp = 640)
@Composable
fun FullPlayerSmall() = WatifyTheme(ThemeChoice.Light) {
    RecordingPreviewContent(PlaybackUi(durationMs = 214_000), liked = false)
}

@PreviewTest
@Preview(name = "lg-m250", widthDp = 360, heightDp = 568)
@Composable
fun FullPlayerLgM250() = WatifyTheme(ThemeChoice.Dark) { RecordingPreviewContent(previewPlaying) }
