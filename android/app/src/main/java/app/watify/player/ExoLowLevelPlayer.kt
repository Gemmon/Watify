package app.watify.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * [LowLevelPlayer] nad ExoPlayerem (jeden element na raz). Wywołania i zdarzenia na wątku głównym.
 * Kolejność zdarzeń ExoPlayera: pojedyncze callbacki (błąd, koniec) przed zbiorczym `onEvents`,
 * więc silnik dostaje [LowLevelPlayer.Listener.onError] / `onEnded` przed `onStateChanged`.
 */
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

    /** Buforowanie przy chęci grania (pauza z zewnątrz w trakcie buforowania to nie „buforowanie”). */
    override val isBuffering: Boolean
        get() = exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING

    override fun positionMs(): Long = exo.currentPosition.coerceAtLeast(0)

    override fun durationMs(): Long? =
        if (exo.mediaItemCount == 0) null else exo.duration.takeIf { it != C.TIME_UNSET && it >= 0 }

    override fun load(url: String, startPositionMs: Long, playWhenReady: Boolean) {
        exo.setMediaItem(MediaItem.fromUri(url), startPositionMs.coerceAtLeast(0))
        exo.playWhenReady = playWhenReady
        exo.prepare()
    }

    override fun play() {
        // Po błędzie lub zatrzymaniu — ponowne przygotowanie tego samego źródła.
        if (exo.playbackState == Player.STATE_IDLE && exo.mediaItemCount > 0) exo.prepare()
        exo.play()
    }

    override fun pause() {
        exo.pause()
    }

    override fun seekTo(positionMs: Long) {
        // Po zakończeniu ExoPlayer ma nadal playWhenReady = true — przewinięcie wznowiłoby odtwarzanie.
        if (exo.playbackState == Player.STATE_ENDED) exo.playWhenReady = false
        exo.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun unload() {
        // stop() przed wyczyszczeniem: pusta lista w stanie READY przeszłaby w ENDED.
        exo.stop()
        exo.clearMediaItems()
    }

    /** Odłącza od ExoPlayera (przed jego zwolnieniem). */
    fun release() {
        listener = null
        exo.removeListener(exoListener)
    }
}
