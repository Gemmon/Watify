package app.watify.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.watify.core.settings.ThemeChoice
import app.watify.core.settings.isDarkTheme

/*
 * How the palette maps to Material (light / dark):
 * - page background: ink-50 / ink-950 → background;
 * - cards, lists, top bar: white / ink-900 → surface, surfaceContainer(Low/Lowest);
 * - raised backgrounds (theme chooser, fields): ink-100 / about Ink800
 *   → surfaceVariant, surfaceContainerHigh(est);
 * - text: ink-900 / ink-50 → onBackground, onSurface; secondary ink-500 / ink-400
 *   → onSurfaceVariant;
 * - filled accent (slider, play, buttons): accent-600 / accent-400 → primary, with ink-950 on it;
 * - accent as text (current track, links): accent-700 / accent-300 → tertiary;
 * - selected menu entry: ink-900 / white 10%, white text → secondaryContainer;
 * - frames: ink-200 70% / white 5% → outlineVariant; ink-200 / white 15% → outline;
 * - error: red-50 and 800 / red-950 and 200 → errorContainer; error text red-700 / red-300 → error.
 */
private val LightColorScheme = lightColorScheme(
    primary = Accent600,
    onPrimary = Ink950,
    primaryContainer = Accent100,
    onPrimaryContainer = Accent900,
    inversePrimary = Accent400,
    secondary = Ink700,
    onSecondary = Color.White,
    secondaryContainer = Ink900,
    onSecondaryContainer = Color.White,
    tertiary = Accent700,
    onTertiary = Color.White,
    tertiaryContainer = Accent50,
    onTertiaryContainer = Accent900,
    background = Ink50,
    onBackground = Ink900,
    surface = Color.White,
    onSurface = Ink900,
    surfaceVariant = Ink100,
    onSurfaceVariant = Ink500,
    surfaceTint = Color.Transparent,
    inverseSurface = Ink900,
    inverseOnSurface = Ink50,
    error = Red700,
    onError = Color.White,
    errorContainer = Red50,
    onErrorContainer = Red800,
    outline = Ink200,
    outlineVariant = Ink200,
    scrim = Ink950,
    surfaceBright = Color.White,
    surfaceDim = Ink100,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Ink100,
    surfaceContainerHighest = Ink100,
)

private val DarkColorScheme = darkColorScheme(
    primary = Accent400,
    onPrimary = Ink950,
    primaryContainer = Accent950,
    onPrimaryContainer = Accent100,
    inversePrimary = Accent600,
    secondary = Ink300,
    onSecondary = Ink950,
    secondaryContainer = Ink800,
    onSecondaryContainer = Color.White,
    tertiary = Accent300,
    onTertiary = Ink950,
    tertiaryContainer = Accent950,
    onTertiaryContainer = Accent100,
    background = Ink950,
    onBackground = Ink50,
    surface = Ink900,
    onSurface = Ink50,
    surfaceVariant = Ink800,
    onSurfaceVariant = Ink400,
    surfaceTint = Color.Transparent,
    inverseSurface = Ink100,
    inverseOnSurface = Ink900,
    error = Red300,
    onError = Red950,
    errorContainer = Red950,
    onErrorContainer = Red200,
    outline = Ink700,
    outlineVariant = Ink800,
    scrim = Color.Black,
    surfaceBright = Ink800,
    surfaceDim = Ink950,
    surfaceContainerLowest = Ink950,
    surfaceContainerLow = Ink900,
    surfaceContainer = Ink900,
    surfaceContainerHigh = Ink800,
    surfaceContainerHighest = Ink800,
)

/** The colours of a theme, also for previews. */
fun watifyColorScheme(dark: Boolean): ColorScheme = if (dark) DarkColorScheme else LightColorScheme

/** Whether the scheme is dark, for colours outside of it (for example the logo). */
val ColorScheme.isDark: Boolean get() = background == Ink950

/**
 * The theme of the app: the ink and accent palette (no dynamic colours of the system), with Figtree
 * and Bricolage Grotesque. [theme] is the user's choice; System follows the setting of the device.
 */
@Composable
fun WatifyTheme(
    theme: ThemeChoice = ThemeChoice.System,
    content: @Composable () -> Unit,
) {
    val darkTheme = isDarkTheme(theme, isSystemInDarkTheme())
    MaterialTheme(
        colorScheme = watifyColorScheme(darkTheme),
        typography = Typography,
        shapes = Shapes,
        content = content,
    )
}
