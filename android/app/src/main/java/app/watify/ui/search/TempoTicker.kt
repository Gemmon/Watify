package app.watify.ui.search

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How long it ticks after a change made without dragging, such as with TalkBack. */
private const val LINGER_MS = 2_000L

/** Quiet: a hint of the tempo, not a metronome (0 to 100). */
private const val VOLUME = 30

private const val CLICK_MS = 25

/**
 * Ticks quietly in the tempo of the slider while it moves (D-067). A tone made by the system,
 * so there is no sound file to ship. It keeps quiet while [musicPlaying] says music plays.
 */
internal class TempoTicker(private val scope: CoroutineScope, private val musicPlaying: () -> Boolean) {
    private var tone: ToneGenerator? = null
    private var intervalMs = 0L
    private var lastTick = 0L
    private var held = false
    private var loop: Job? = null
    private var ending: Job? = null

    /**
     * Ticks at [bpm], or changes the tempo of the ticking under way without losing the beat.
     * While [held] it goes on until [letGo] or [stop], otherwise it ends by itself.
     */
    fun tickAt(bpm: Int, held: Boolean) {
        this.held = held
        ending?.cancel()
        ending = if (held) null else scope.launch { delay(LINGER_MS); stop() }
        intervalMs = 60_000L / bpm
        val running = loop?.isActive == true
        loop?.cancel()
        val wait = if (running) (lastTick + intervalMs - SystemClock.uptimeMillis()).coerceAtLeast(0) else 0
        loop = scope.launch {
            delay(wait)
            while (isActive) {
                if (!musicPlaying()) click()
                lastTick = SystemClock.uptimeMillis()
                delay(intervalMs)
            }
        }
    }

    /** The finger left the slider: a drag stops at once, a change without one lingers. */
    fun letGo() {
        if (held) stop()
    }

    fun stop() {
        loop?.cancel()
        ending?.cancel()
        loop = null
        ending = null
        held = false
    }

    fun release() {
        stop()
        tone?.release()
        tone = null
    }

    private fun click() {
        val generator = tone ?: try {
            ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME).also { tone = it }
        } catch (_: RuntimeException) {
            return // No sound on this device: the slider works without it.
        }
        generator.startTone(ToneGenerator.TONE_PROP_BEEP, CLICK_MS)
    }
}

/** A ticker that lives as long as the screen that asks for it. */
@Composable
internal fun rememberTempoTicker(musicPlaying: () -> Boolean): TempoTicker {
    val scope = rememberCoroutineScope()
    val playing = rememberUpdatedState(musicPlaying)
    val ticker = remember(scope) { TempoTicker(scope) { playing.value() } }
    DisposableEffect(ticker) { onDispose { ticker.release() } }
    return ticker
}
