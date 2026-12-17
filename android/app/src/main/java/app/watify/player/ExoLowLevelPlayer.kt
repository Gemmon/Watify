package app.watify.player

import androidx.media3.common.util.UnstableApi
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * [LowLevelPlayer] over ExoPlayer, one item at a time, on the main thread. ExoPlayer reports an error
 * or the end before the collected `onEvents`, so the engine gets [LowLevelPlayer.Listener.onError] and
 * `onEnded` before `onStateChanged`.
 */
@OptIn(UnstableApi::class)
class ExoLowLevelPlayer(private val exo: ExoPlayer) : LowLevelPlayer {
    private var listener: LowLevelPlayer.Listener? = null

    private val exoListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            listener?.onError()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && exo.mediaItemCount > 0) listener?.onEnded()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                )
            ) {
                listener?.onStateChanged()
            }
        }
    }

    init {
        exo.addListener(exoListener)
    }

    override fun setListener(listener: LowLevelPlayer.Listener?) {
        this.listener = listener
    }

    override val isPlaying: Boolean get() = exo.isPlaying

    /** Waiting for data while music is wanted; a pause from outside during that is not buffering. */
    override val isBuffering: Boolean
        get() = exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING

    override fun positionMs(): Long = exo.currentPosition.coerceAtLeast(0)

    override fun durationMs(): Long? =
        if (exo.mediaItemCount == 0) null else exo.duration.takeIf { it != C.TIME_UNSET && it >= 0 }

    override fun load(trackId: String, url: String, startPositionMs: Long, playWhenReady: Boolean) {
        // The cache key is the track: a presigned URL is different every time (P4).
        val item = MediaItem.Builder().setUri(url).setCustomCacheKey(trackId).build()
        exo.setMediaItem(item, startPositionMs.coerceAtLeast(0))
        exo.playWhenReady = playWhenReady
        exo.prepare()
    }

    override fun play() {
        // After an error or a stop the same source is prepared again.
        if (exo.playbackState == Player.STATE_IDLE && exo.mediaItemCount > 0) exo.prepare()
        exo.play()
    }

    override fun pause() {
        exo.pause()
    }

    override fun seekTo(positionMs: Long) {
        // At the end ExoPlayer keeps playWhenReady = true, so seeking would start the music again.
        if (exo.playbackState == Player.STATE_ENDED) exo.playWhenReady = false
        exo.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun setSpeed(speed: Float) {
        // Sonic keeps the pitch; the speed stays for later media items.
        exo.setPlaybackSpeed(speed)
    }

    override fun unload() {
        // stop() comes first: an empty list in the READY state would turn into ENDED.
        exo.stop()
        exo.clearMediaItems()
    }

    /** Detaches from ExoPlayer before it is released. */
    fun release() {
        listener = null
        exo.removeListener(exoListener)
    }
}
