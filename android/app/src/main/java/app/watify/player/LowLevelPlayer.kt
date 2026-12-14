package app.watify.player

/** Cienka warstwa nad ExoPlayerem (EN w docs/mobile-spec.md). Wywołania na wątku głównym. */
interface LowLevelPlayer {
    interface Listener {
        /** Zmiana isPlaying / isBuffering / duration. */
        fun onStateChanged()

        /** Koniec bieżącego źródła. */
        fun onEnded()

        /** Błąd odtwarzania (np. wygasły link). */
        fun onError()
    }

    fun setListener(listener: Listener?)
    val isPlaying: Boolean
    val isBuffering: Boolean
    fun positionMs(): Long

    /** null = nieznany. */
    fun durationMs(): Long?

    /** Podmienia źródło, przygotowuje od [startPositionMs]; gra od razu ⇔ [playWhenReady]. */
    fun load(url: String, startPositionMs: Long, playWhenReady: Boolean)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /** Zatrzymuje i usuwa źródło. */
    fun unload()
}
