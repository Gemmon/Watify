package app.watify.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.watify.core.settings.ThemeChoice
import app.watify.ui.theme.WatifyTheme
import kotlin.math.max

/** Colours and layout ready to draw, worked out once per seed. */
internal class CoverSpec(seed: String) {
    private val palette = coverPalette(seed)
    val geometry = coverGeometry(seed)
    val base = palette.base.toColor()
    val band = palette.band.toColor()
    val core = palette.core.toColor()
}

private fun Oklch.toColor() = Color(0xFF000000.toInt() or oklchToSrgb(this))

/**
 * A cover made from the id of the track: sound waves around a point. The same id always gives the same
 * cover. Drawn in a 100 by 100 view box that fills the whole space (what sticks out is cut).
 * Decoration, so TalkBack skips it.
 */
@Composable
fun Cover(seed: String, modifier: Modifier = Modifier) {
    val spec = remember(seed) { CoverSpec(seed) }
    Canvas(modifier.clipToBounds()) {
        // The scale fills the whole field and the drawing is centred.
        val scale = max(size.width, size.height) / 100f
        val dx = (size.width - 100f * scale) / 2f
        val dy = (size.height - 100f * scale) / 2f
        val (cx, cy, rings) = spec.geometry
        val center = Offset(dx + cx * scale, dy + cy * scale)
        val step = 150f / rings

        drawRect(spec.base)
        for (i in 0 until rings) {
            val r = step * (rings - i)
            drawCircle(
                color = if (i % 2 == 0) spec.band else spec.base,
                radius = r * scale,
                center = center,
                alpha = 0.35f + (i.toFloat() / rings) * 0.65f,
            )
        }
        drawCircle(spec.core, radius = step * 0.45f * scale, center = center)
    }
}

/** Fixed ids, to compare previews. */
internal val PREVIEW_COVER_SEEDS = listOf(
    "",
    "a",
    "r1",
    "00000000-0000-0000-0000-000000000000",
    "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f",
    "d8e1f0a2-5c6b-4f7e-8a9d-0b1c2d3e4f50",
    "zażółć",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CoverGridPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.background) {
        FlowRow(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PREVIEW_COVER_SEEDS.forEach { seed ->
                Column(Modifier.width(96.dp)) {
                    Cover(seed, Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)))
                    Text(
                        if (seed.isEmpty()) "\"\"" else seed,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Pole niekwadratowe — sprawdzenie skalowania „slice”.
            Cover("r1", Modifier.size(width = 200.dp, height = 96.dp).clip(RoundedCornerShape(8.dp)))
        }
    }
}

@Preview(name = "Covers, light", widthDp = 360)
@Composable
private fun CoverGridLightPreview() {
    WatifyTheme(ThemeChoice.Light) { CoverGridPreviewContent() }
}

@Preview(name = "Covers, dark", widthDp = 360)
@Composable
private fun CoverGridDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { CoverGridPreviewContent() }
}
