package app.watify.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import app.watify.core.settings.ThemeChoice
import app.watify.ui.common.CoverGridPreviewContent
import app.watify.ui.menu.AppMenuPreviewContent
import app.watify.ui.track.PlaybackUi
import app.watify.ui.track.TrackPreviewContent
import app.watify.ui.track.previewPlaying
import app.watify.ui.tracks.TrackListPreviewContent
import app.watify.ui.theme.WatifyTheme

// Previews as pictures, light and dark: `./gradlew :app:updateDebugScreenshotTest`.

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
fun ListLight() = WatifyTheme(ThemeChoice.Light) { TrackListPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun ListDark() = WatifyTheme(ThemeChoice.Dark) { TrackListPreviewContent() }

@PreviewTest
@Preview(name = "light", widthDp = 360)
@Composable
fun ListPlayingLight() = WatifyTheme(ThemeChoice.Light) { TrackListPreviewContent(currentIndex = 1) }

@PreviewTest
@Preview(name = "dark", widthDp = 360)
@Composable
fun ListPlayingDark() = WatifyTheme(ThemeChoice.Dark) { TrackListPreviewContent(currentIndex = 1) }

@PreviewTest
@Preview(name = "light", widthDp = 360, heightDp = 640)
@Composable
fun TrackLight() = WatifyTheme(ThemeChoice.Light) { TrackPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "dark", widthDp = 360, heightDp = 640)
@Composable
fun TrackDark() = WatifyTheme(ThemeChoice.Dark) { TrackPreviewContent(previewPlaying) }

@PreviewTest
@Preview(name = "light", widthDp = 360, heightDp = 640)
@Composable
fun TrackIdleLight() = WatifyTheme(ThemeChoice.Light) { TrackPreviewContent(PlaybackUi(durationMs = 214_000)) }

@PreviewTest
@Preview(name = "light", widthDp = 360, heightDp = 760)
@Composable
fun DrawerLight() = WatifyTheme(ThemeChoice.Light) { AppMenuPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = 360, heightDp = 760)
@Composable
fun DrawerDark() = WatifyTheme(ThemeChoice.Dark) { AppMenuPreviewContent() }
