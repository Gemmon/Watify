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
 * Which web token (web/src/index.css, docs/design/tokens.md) each Material role matches:
 * - background → background; surface → surface and surfaceContainer(Low/Lowest);
 * - foreground → onBackground, onSurface;
 * - muted → surfaceVariant, surfaceContainerHigh(est); muted-foreground → onSurfaceVariant;
 * - border → outlineVariant (cards, dividers); input → outline (fields: at least 3:1);
 * - primary → primary, and tertiary for Material's own use: accent text, and what Material draws with
 *   it by itself (text buttons, radios, sliders, progress);
 * - action, action-foreground → ColorScheme.action and onAction below: filled buttons. Never text and
 *   never a thin control: it has 1.85:1 on white;
 * - danger → error.
 * The selected menu entry is foreground on background in light, muted in dark → secondaryContainer.
 */
private val LightColorScheme = lightColorScheme(
    primary = Accent700,
    onPrimary = Color.White,
    primaryContainer = Accent100,
    onPrimaryContainer = Accent900,
    inversePrimary = Accent300,
    secondary = Ink700,
    onSecondary = Color.White,
    secondaryContainer = Ink900,
    onSecondaryContainer = Ink50,
    tertiary = Accent700,
    onTertiary = Color.White,
    tertiaryContainer = Accent50,
    onTertiaryContainer = Accent900,
    background = Ink50,
    onBackground = Ink900,
    surface = Color.White,
    onSurface = Ink900,
    surfaceVariant = Ink100,
    onSurfaceVariant = Ink600,
    surfaceTint = Color.Transparent,
    inverseSurface = Ink900,
    inverseOnSurface = Ink50,
    error = Red700,
    onError = Color.White,
    errorContainer = Red50,
    onErrorContainer = Red800,
    outline = Ink450,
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
    primary = Accent300,
    onPrimary = Ink950,
    primaryContainer = Accent950,
    onPrimaryContainer = Accent100,
    inversePrimary = Accent700,
    secondary = Ink300,
    onSecondary = Ink950,
    secondaryContainer = Ink800,
    onSecondaryContainer = Ink100,
    tertiary = Accent300,
    onTertiary = Ink950,
    tertiaryContainer = Accent950,
    onTertiaryContainer = Accent100,
    background = Ink950,
    onBackground = Ink100,
    surface = Ink925,
    onSurface = Ink100,
    surfaceVariant = Ink800,
    onSurfaceVariant = Ink400,
    surfaceTint = Color.Transparent,
    inverseSurface = Ink100,
    inverseOnSurface = Ink900,
    error = Red400,
    onError = Red950,
    errorContainer = Red950,
    onErrorContainer = Red200,
    outline = Ink500,
    outlineVariant = Ink800,
    scrim = Color.Black,
    surfaceBright = Ink800,
    surfaceDim = Ink950,
    surfaceContainerLowest = Ink950,
    surfaceContainerLow = Ink925,
    surfaceContainer = Ink925,
    surfaceContainerHigh = Ink800,
    surfaceContainerHighest = Ink800,
)

/** The colours of a theme, also for previews. */
fun watifyColorScheme(dark: Boolean): ColorScheme = if (dark) DarkColorScheme else LightColorScheme

/** Web `action`: the fill of buttons, the same in both themes. Not for text or thin lines. */
val ColorScheme.action: Color get() = Accent400

/** Web `action-foreground`: text and icons on [action]. */
val ColorScheme.onAction: Color get() = Ink950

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
