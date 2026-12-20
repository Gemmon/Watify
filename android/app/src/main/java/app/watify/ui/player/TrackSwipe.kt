package app.watify.ui.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign

enum class TrackSwipe { Previous, Next }

/**
 * What a finished horizontal swipe does (P7): to the left is the next track, to the right the previous
 * one. Null for a swipe that is too short and too slow, that was flung back, or that has nowhere to go.
 */
fun trackSwipe(
    dragPx: Float,
    velocityPx: Float,
    distanceThresholdPx: Float,
    velocityThresholdPx: Float,
    canPrevious: Boolean,
    canNext: Boolean,
): TrackSwipe? {
    if (dragPx == 0f) return null
    val flung = abs(velocityPx) >= velocityThresholdPx
    val accepted = if (flung) sign(velocityPx) == sign(dragPx) else abs(dragPx) >= distanceThresholdPx
    return when {
        !accepted -> null
        dragPx < 0f -> TrackSwipe.Next.takeIf { canNext }
        else -> TrackSwipe.Previous.takeIf { canPrevious }
    }
}

/** How far the content moves under the finger: less when there is no track on that side. */
fun swipeOffset(dragPx: Float, canPrevious: Boolean, canNext: Boolean): Float {
    val free = if (dragPx < 0f) canNext else canPrevious
    return if (free) dragPx else dragPx * BLOCKED_RESISTANCE
}

private const val BLOCKED_RESISTANCE = 0.2f
private const val SLIDE_MS = 140
private val DistanceThreshold = 80.dp
private val VelocityThreshold = 800.dp

/** The swipe of one surface: [trackSwipeArea] takes the finger, [trackSwipeContent] moves with it. */
@Stable
class TrackSwipeState internal constructor(
    private val distanceThresholdPx: Float,
    private val velocityThresholdPx: Float,
    private val canPrevious: () -> Boolean,
    private val canNext: () -> Boolean,
    private val onSwipe: (TrackSwipe) -> Unit,
) {
    internal var offset by mutableFloatStateOf(0f)
        private set
    internal var widthPx by mutableFloatStateOf(0f)

    /** The way of the finger, without the resistance. */
    private var drag = 0f

    /** The content is on its way out or back in: one swipe changes one track. */
    private var isChanging = false

    internal val draggable = DraggableState { delta ->
        if (!isChanging) {
            drag += delta
            offset = swipeOffset(drag, canPrevious(), canNext())
        }
    }

    internal fun onStarted() {
        if (!isChanging) drag = offset
    }

    internal suspend fun onStopped(velocity: Float) {
        if (isChanging) return
        val swipe = trackSwipe(drag, velocity, distanceThresholdPx, velocityThresholdPx, canPrevious(), canNext())
        drag = 0f
        if (swipe == null) {
            animate(offset, 0f) { value, _ -> if (!isChanging && drag == 0f) offset = value }
            return
        }
        isChanging = true
        try {
            val exit = if (swipe == TrackSwipe.Next) -widthPx else widthPx
            animate(offset, exit, animationSpec = tween(SLIDE_MS)) { value, _ -> offset = value }
            onSwipe(swipe)
            animate(-exit, 0f, animationSpec = tween(SLIDE_MS)) { value, _ -> offset = value }
        } finally {
            offset = 0f
            isChanging = false
        }
    }
}

@Composable
fun rememberTrackSwipeState(
    canPrevious: Boolean,
    canNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
): TrackSwipeState {
    val density = LocalDensity.current
    val currentCanPrevious by rememberUpdatedState(canPrevious)
    val currentCanNext by rememberUpdatedState(canNext)
    val currentOnPrevious by rememberUpdatedState(onPrevious)
    val currentOnNext by rememberUpdatedState(onNext)
    return remember(density) {
        TrackSwipeState(
            distanceThresholdPx = with(density) { DistanceThreshold.toPx() },
            velocityThresholdPx = with(density) { VelocityThreshold.toPx() },
            canPrevious = { currentCanPrevious },
            canNext = { currentCanNext },
            onSwipe = { swipe ->
                when (swipe) {
                    TrackSwipe.Previous -> currentOnPrevious()
                    TrackSwipe.Next -> currentOnNext()
                }
            },
        )
    }
}

/**
 * Where the finger swipes. It takes horizontal drags also when there is nowhere to go, so a swipe here
 * never opens the side menu.
 */
fun Modifier.trackSwipeArea(state: TrackSwipeState): Modifier = this
    .onSizeChanged { state.widthPx = it.width.toFloat() }
    .draggable(
        state = state.draggable,
        orientation = Orientation.Horizontal,
        onDragStarted = { state.onStarted() },
        onDragStopped = { velocity -> state.onStopped(velocity) },
    )

/** What moves with the finger, fading towards the edge. */
fun Modifier.trackSwipeContent(state: TrackSwipeState): Modifier = graphicsLayer {
    translationX = state.offset
    alpha = if (state.widthPx > 0f) 1f - (abs(state.offset) / state.widthPx).coerceIn(0f, 1f) else 1f
}
