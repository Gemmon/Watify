package app.watify.player

import androidx.compose.material.icons.filled.Close
import app.watify.core.Clock
import app.watify.player.queue.QueueTrack
import kotlin.math.roundToLong

enum class ListenEnd { Complete, Skip, Stop, Close }

/** Receives listen events, for example to store and send them. */
interface ListenSink {
    /** Who is listening; null for a guest, who makes no events (E7). */
    fun userId(): String?
    fun start(userId: String, track: QueueTrack, positionMs: Long)
    fun end(userId: String, track: QueueTrack, positionMs: Long, listenedMs: Long, reason: ListenEnd)
}

/**
 * Turns playback into listens: rules E1 to E4 in docs/mobile/android-contract.md. [PlaybackEngine]
 * tells it what happens, always on the main thread.
 */
class ListenTracker(private val sink: ListenSink, private val clock: Clock) {
    private class Listen(val track: QueueTrack, val userId: String?) {
        var listenedMs = 0L

        /** Set while the track plays, since the last time it was counted. */
        var playingSince: Long? = null
    }

    private var listen: Listen? = null

    /** The playback speed (D-083): the time listened is track time, so a minute at 2× counts two. */
    private var speed = 1f

    /** The speed changes; the time played so far counts at the old one. */
    fun speedChanged(speed: Float) {
        val current = listen
        val since = current?.playingSince
        if (current != null && since != null) {
            val now = clock.nowMillis()
            current.listenedMs += trackTime(now - since)
            current.playingSince = now
        }
        this.speed = speed
    }

    private fun trackTime(clockMs: Long): Long = (clockMs.coerceAtLeast(0) * speed.toDouble()).roundToLong()

    /** [track] plays now. Saying so again changes nothing. */
    fun playing(track: QueueTrack, positionMs: Long) {
        val open = listen
        if (open != null && open.track.uid != track.uid) end(ListenEnd.Skip, positionMs)
        val current = listen ?: Listen(track, sink.userId()).also {
            listen = it
            it.userId?.let { user -> sink.start(user, track, positionMs) }
        }
        if (current.playingSince == null) current.playingSince = clock.nowMillis()
    }

    /** Paused or waiting for data: the listen stays open, its time stands still. */
    fun paused() {
        val current = listen ?: return
        val since = current.playingSince ?: return
        current.listenedMs += trackTime(clock.nowMillis() - since)
        current.playingSince = null
    }

    /** Closes the open listen; without one it does nothing. */
    fun end(reason: ListenEnd, positionMs: Long) {
        paused()
        val closed = listen ?: return
        listen = null
        // Someone who logged in or out in between did not hear all of it.
        if (closed.userId != null && closed.userId == sink.userId()) {
            sink.end(closed.userId, closed.track, positionMs, closed.listenedMs, reason)
        }
    }
}
