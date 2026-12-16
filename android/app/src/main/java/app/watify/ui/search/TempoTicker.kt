package app.watify.ui.search

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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

private const val SAMPLE_RATE = 44_100

/** Louder than on the web (0.24): a phone speaker is small. */
private const val LOUDNESS = 0.55

/**
 * One short knock, as on wood, the same as `click` in web/src/player/tempo-tick.ts: a triangle
 * wave whose pitch falls from 450 to 320 Hz in 25 ms while the sound dies away in 70 ms.
 */
internal fun knock(sampleRate: Int = SAMPLE_RATE, loudness: Double = LOUDNESS): ShortArray {
    val length = sampleRate * 80 / 1000
    var phase = 0.0
    return ShortArray(length) { i ->
        val t = i.toDouble() / sampleRate
        val frequency = 450.0 * Math.pow(320.0 / 450.0, (t / 0.025).coerceAtMost(1.0))
        val gain = loudness * Math.pow(0.0001 / loudness, (t / 0.07).coerceAtMost(1.0))
        phase = (phase + frequency / sampleRate) % 1.0
        val triangle = 4 * Math.abs(phase - 0.5) - 1
        (triangle * gain * Short.MAX_VALUE).toInt().toShort()
    }
}

/**
 * Ticks in the tempo of the slider while it moves (D-067), with a [knock] drawn in code, so there
 * is no sound file to ship. It keeps quiet while [musicPlaying] says music plays.
 */
internal class TempoTicker(private val scope: CoroutineScope, private val musicPlaying: () -> Boolean) {
    private var track: AudioTrack? = null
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
        track?.release()
        track = null
    }

    private fun click() {
        val player = track ?: try {
            open().also { track = it }
        } catch (_: RuntimeException) {
            return // No sound on this device: the slider works without it.
        }
        // A static track plays its one knock again from the start.
        player.stop()
        player.reloadStaticData()
        player.play()
    }

    private fun open(): AudioTrack {
        val samples = knock()
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        track.write(samples, 0, samples.size)
        return track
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
