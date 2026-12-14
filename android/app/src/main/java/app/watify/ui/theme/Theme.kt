package app.watify.ui.theme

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
 * Odpowiedniki klas Tailwinda z frontend/ (bez `dark:` → jasny, z `dark:` → ciemny):
 * - tło strony: bg-ink-50 / dark:bg-ink-950 → background;
 * - karty, listy, pasek górny: bg-white / dark:bg-ink-900(/60) → surface, surfaceContainer(Low/Lowest);
 * - wyróżnione tła (hover, przełącznik motywu, pola): bg-ink-100 / dark:bg-white/5–10 ≈ Ink800
 *   → surfaceVariant, surfaceContainerHigh(est);
 * - tekst: text-ink-900 / dark:text-ink-50 → onBackground, onSurface; drugorzędny text-ink-500 / dark:text-ink-400
 *   → onSurfaceVariant;
 * - akcent wypełnień (suwak .seek, Play, przyciski): accent-600 / dark:accent-400 → primary, tekst na nim ink-950;
 * - akcent jako tekst (ranking, bieżący utwór, linki): accent-700 / dark:accent-300 → tertiary;
 * - aktywna pozycja menu: bg-ink-900 text-white / dark:bg-white/10 text-white → secondaryContainer;
 * - ramki: ring-ink-200/70 / dark:ring-white/5 → outlineVariant; border-ink-200 / dark:border-white/15 → outline;
 * - błąd: ErrorBox red-50/800 / dark:red-950/200 → errorContainer; tekst błędu red-700 / dark:red-300 → error.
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

/** Kolorystyka motywu (także dla podglądów). */
fun watifyColorScheme(dark: Boolean): ColorScheme = if (dark) DarkColorScheme else LightColorScheme

/** Czy schemat jest ciemny — dla miejsc, gdzie web ma osobne `dark:` spoza ColorScheme (np. logo). */
val ColorScheme.isDark: Boolean get() = background == Ink950

/**
 * Motyw aplikacji: paleta ink/accent z webu (bez dynamicznych kolorów systemu), kroje Figtree i Bricolage Grotesque.
 * [theme] — wybór użytkownika (Jasny / Ciemny / Systemowy); „Systemowy” śledzi ustawienie systemu.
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
