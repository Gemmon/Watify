package app.watify.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.watify.ui.common.coverPalette
import app.watify.ui.common.oklchToSrgb
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG AA of the pairs in docs/design/tokens.md: 4.5:1 for text, 3:1 for field edges and controls. */
class ContrastTest {
    private val schemes = listOf(watifyColorScheme(dark = false), watifyColorScheme(dark = true))

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun check(scheme: ColorScheme, name: String, color: Color, background: Color, atLeast: Float) {
        val value = contrast(color, background)
        assertTrue("$name, dark = ${scheme.isDark}: $value", value >= atLeast)
    }

    @Test
    fun `text, field edges and buttons have enough contrast`() = schemes.forEach { scheme ->
        listOf(scheme.background, scheme.surface).forEach { background ->
            check(scheme, "onSurface", scheme.onSurface, background, 4.5f)
            check(scheme, "onSurfaceVariant", scheme.onSurfaceVariant, background, 4.5f)
            check(scheme, "primary", scheme.primary, background, 4.5f)
            check(scheme, "error", scheme.error, background, 4.5f)
            check(scheme, "outline", scheme.outline, background, 3f)
        }
        check(scheme, "onAction", scheme.onAction, scheme.action, 4.5f)
        check(scheme, "onPrimary", scheme.onPrimary, scheme.primary, 4.5f)
        check(scheme, "selected entry", scheme.onSecondaryContainer, scheme.secondaryContainer, 4.5f)
        check(scheme, "selected icon", scheme.action, scheme.secondaryContainer, 3f)
    }

    @Test
    fun `the header of a playlist is readable on every colour a cover can give`() = schemes.forEach { scheme ->
        repeat(500) { i ->
            val band = Color(0xFF000000.toInt() or oklchToSrgb(coverPalette("seed-$i").band))
            val top = band.copy(alpha = 0.45f).compositeOver(scheme.background)
            check(scheme, "title on seed-$i", scheme.onBackground, top, 4.5f)
            check(scheme, "small text on seed-$i", scheme.secondary, top, 4.5f)
        }
    }
}
