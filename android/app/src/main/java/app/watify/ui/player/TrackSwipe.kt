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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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
private const val NEXT_WAIT_MS = 600L
private const val PREVIOUS_WAIT_MS = 150L
private val DistanceThreshold = 80.dp
private val VelocityThreshold = 800.dp
private val OpenThreshold = 32.dp

/** The swipe of one surface: [trackSwipeArea] takes the finger, [trackSwipeContent] moves with it. */
@Stable
class TrackSwipeState internal constructor(
    private val distanceThresholdPx: Float,
    private val velocityThresholdPx: Float,
    private val canPrevious: () -> Boolean,
    private val canNext: () -> Boolean,
    private val trackKey: () -> Any?,
    private val onSwipe: (TrackSwipe) -> Unit,
) {
    internal var offset by mutableFloatStateOf(0f)
        private set
    internal var widthPx by mutableFloatStateOf(0f)

    /** The way of the finger, without the resistance. */
    private var drag = 0f

    /** A new gesture takes over from the animation of the one before. */
    private var gesture = 0

    /** Accepted, and done when the content has slid out, or at once when the next gesture starts. */
    private var pending: TrackSwipe? = null
    private var isEntering = false

    internal val draggable = DraggableState { delta ->
        drag += delta
        offset = swipeOffset(drag, canPrevious(), canNext())
    }

    internal fun onStarted() {
        gesture++
        val unfinished = pending
        if (unfinished != null || isEntering) offset = 0f
        pending = null
        isEntering = false
        drag = offset
        unfinished?.let(onSwipe)
    }

    internal suspend fun onStopped(velocity: Float) {
        val own = gesture
        val swipe = trackSwipe(drag, velocity, distanceThresholdPx, velocityThresholdPx, canPrevious(), canNext())
        if (swipe == null) {
            slide(own, from = offset, to = 0f)
            return
        }
        pending = swipe
        val exit = if (swipe == TrackSwipe.Next) -widthPx else widthPx
        slide(own, from = offset, to = exit)
        if (gesture != own) return
        pending = null
        isEntering = true
        val before = trackKey()
        onSwipe(swipe)
        // The player answers a moment later; sliding in before that would show the old track again.
        // "Previous" may only go back to the start, and then no other track comes.
        val wait = if (swipe == TrackSwipe.Next) NEXT_WAIT_MS else PREVIOUS_WAIT_MS
        withTimeoutOrNull(wait) { snapshotFlow { trackKey() }.first { it != before } }
        slide(own, from = -exit, to = 0f)
        if (gesture == own) isEntering = false
    }

    private suspend fun slide(own: Int, from: Float, to: Float) {
        if (gesture != own) return
        animate(from, to, animationSpec = tween(SLIDE_MS)) { value, _ -> if (gesture == own) offset = value }
    }
}

@Composable
fun rememberTrackSwipeState(
    /** Another value once another track shows. */
    trackKey: Any?,
    canPrevious: Boolean,
    canNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
): TrackSwipeState {
    val density = LocalDensity.current
    val currentKey = rememberUpdatedState(trackKey)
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
            trackKey = { currentKey.value },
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

/** Calls [onOpen] once per gesture, as soon as the finger has gone up far enough (P7). */
@Composable
fun Modifier.openOnSwipeUp(onOpen: () -> Unit): Modifier {
    val threshold = with(LocalDensity.current) { OpenThreshold.toPx() }
    val currentOnOpen by rememberUpdatedState(onOpen)
    val gesture = remember(threshold) { SwipeUp(threshold) { currentOnOpen() } }
    return draggable(
        state = gesture.draggable,
        orientation = Orientation.Vertical,
        onDragStarted = { gesture.start() },
    )
}

internal class SwipeUp(private val thresholdPx: Float, private val onOpen: () -> Unit) {
    private var drag = 0f
    private var isOpened = false
    val draggable = DraggableState(::move)

    fun start() {
        drag = 0f
        isOpened = false
    }

    fun move(delta: Float) {
        drag += delta
        if (isOpened || drag > -thresholdPx) return
        isOpened = true
        onOpen()
    }
}

/** What moves with the finger, fading towards the edge. */
fun Modifier.trackSwipeContent(state: TrackSwipeState): Modifier = graphicsLayer {
    translationX = state.offset
    alpha = if (state.widthPx > 0f) 1f - (abs(state.offset) / state.widthPx).coerceIn(0f, 1f) else 1f
}
