package app.watify.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import app.watify.core.settings.ThemeChoice
import app.watify.ui.common.CoverGridPreviewContent
import app.watify.ui.menu.AppMenuPreviewContent
import app.watify.ui.recording.PlaybackUi
import app.watify.ui.recording.RecordingPreviewContent
import app.watify.ui.recording.previewPlaying
import app.watify.ui.recordings.RecordingListPreviewContent
import app.watify.ui.theme.WatifyTheme

// Zrzuty podglądów redesignu (jasny i ciemny) — `./gradlew :app:updateDebugScreenshotTest`;
// PNG w app/src/screenshotTestDebug/reference/. Okładki z id z tabeli CV (docs/mobile-spec.md).

@PreviewTest
@Preview(name = "light", widthDp = 360)
@Composable
fun CoversLight() = WatifyTheme(ThemeChoice.Light) { CoverGridPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun CoversDark() = WatifyTheme(ThemeChoice.Dark) { CoverGridPreviewContent() }

@PreviewTest
@Preview(name = "light", widthDp = 360)
@Composable
fun ListLight() = WatifyTheme(ThemeChoice.Light) { RecordingListPreviewContent(ranked = false) }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun ListDark() = WatifyTheme(ThemeChoice.Dark) { RecordingListPreviewContent(ranked = false) }

@PreviewTest
@Preview(name = "light", widthDp = 360)
@Composable
fun RankingLight() = WatifyTheme(ThemeChoice.Light) { RecordingListPreviewContent(ranked = true) }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun RankingDark() = WatifyTheme(ThemeChoice.Dark) { RecordingListPreviewContent(ranked = true) }

@PreviewTest
@Preview(name = "light", widthDp = 360, heightDp = 640)
@Composable
fun RecordingLight() = WatifyTheme(ThemeChoice.Light) { RecordingPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "dark", widthDp = 360, heightDp = 640)
@Composable
fun RecordingDark() = WatifyTheme(ThemeChoice.Dark) { RecordingPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "light", widthDp = 360, heightDp = 640)
@Composable
fun RecordingIdleLight() = WatifyTheme(ThemeChoice.Light) { RecordingPreviewContent(PlaybackUi(durationMs = 214_000)) }

@PreviewTest
@Preview(name = "light", widthDp = 360, heightDp = 760)
@Composable
fun DrawerLight() = WatifyTheme(ThemeChoice.Light) { AppMenuPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = 360, heightDp = 760)
@Composable
fun DrawerDark() = WatifyTheme(ThemeChoice.Dark) { AppMenuPreviewContent() }
