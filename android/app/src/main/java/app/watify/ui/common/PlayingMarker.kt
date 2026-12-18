package app.watify.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.watify.ui.theme.Ink950
import kotlin.math.PI
import kotlin.math.cos

private const val BARS = 3

/** The veil over the cover of the track in the player: moving bars while it plays, a play sign when paused. */
@Composable
fun PlayingMarker(isPlaying: Boolean, modifier: Modifier = Modifier, signSize: Dp = 20.dp) {
    Box(modifier.background(Ink950.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
        if (isPlaying) {
            PlayingBars(Modifier.size(signSize))
        } else {
            Icon(WatIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(signSize))
        }
    }
}

/**
 * As `.playing-bars` in web/src/index.css. The time is read while drawing, so nothing recomposes; with
 * the system's animations turned off Compose ends the animation at once and the bars stand still.
 */
@Composable
private fun PlayingBars(modifier: Modifier) {
    val time by rememberInfiniteTransition(label = "playing").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "bars",
    )
    Canvas(modifier) {
        val width = size.width / (BARS * 2 - 1)
        repeat(BARS) { i ->
            val height = size.height * playingBarHeight(time, i)
            drawRoundRect(
                Color.White,
                topLeft = Offset(i * 2 * width, size.height - height),
                size = Size(width, height),
                cornerRadius = CornerRadius(width / 2),
            )
        }
    }
}

/** The height of bar [index], from 0.35 to 1, at [time] (0 to 1) of the loop; each is a third ahead. */
internal fun playingBarHeight(time: Float, index: Int): Float {
    val phase = time + index / BARS.toFloat()
    return 0.35f + 0.65f * (1f - cos(2 * PI * phase).toFloat()) / 2f
}
