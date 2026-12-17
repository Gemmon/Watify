package app.watify.player

/** A thin layer over ExoPlayer, called on the main thread. */
interface LowLevelPlayer {
    interface Listener {
        /** Zmiana isPlaying / isBuffering / duration. */
        fun onStateChanged()

        /** The end of the current source. */
        fun onEnded()

        /** A playback error, for example an expired link. */
        fun onError()
    }

    fun setListener(listener: Listener?)
    val isPlaying: Boolean
    val isBuffering: Boolean
    fun positionMs(): Long

    /** null while unknown. */
    fun durationMs(): Long?

    /** Replaces the source; its bytes are cached under [trackId] (P4). */
    fun load(trackId: String, url: String, startPositionMs: Long, playWhenReady: Boolean)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /** The playback speed, in pitch (D-083); it holds for every source after it. */
    fun setSpeed(speed: Float)

    /** Stops and drops the source. */
    fun unload()
}
