package app.watify.player

import app.watify.player.queue.EMPTY_QUEUE
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import kotlinx.coroutines.flow.StateFlow
import app.watify.player.queue.current as queueCurrent
import app.watify.player.queue.next as queueNext
import app.watify.player.queue.prev as queuePrev

// Odtwarzacz widziany z UI — „Odtwarzacz dla UI” w docs/mobile-spec.md (etap 6).

enum class PlaybackStatus { Idle, Buffering, Playing, Paused, Ended, Error }

data class PlayerUiState(
    val queue: QueueState = EMPTY_QUEUE,
    val manual: Set<String> = emptySet(),
    val source: QueueSource? = null,
    /** Idle ⇔ brak bieżącego. Bieżący bez wczytanego linku → Paused. */
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val positionMs: Long = 0,
    /** Z odtwarzacza, gdy znany; inaczej `durationSeconds * 1000` bieżącego; brak bieżącego → null. */
    val durationMs: Long? = null,
    /** Trwa pobieranie podpisanego linku. */
    val isPreparing: Boolean = false,
    /** Komunikat do pokazania (Snackbar); null = brak. */
    val notice: String? = null,
) {
    val current: QueueTrack? get() = queueCurrent(queue)

    /** Użytkownik chce grać: Playing, Buffering albo isPreparing. */
    val isActive: Boolean
        get() = status == PlaybackStatus.Playing || status == PlaybackStatus.Buffering || isPreparing

    val hasNext: Boolean get() = queueNext(queue) != null
    val hasPrev: Boolean get() = queuePrev(queue) != null
}

/** Jedyny odtwarzacz aplikacji (w serwisie); ViewModele znają tylko ten interfejs. */
interface MusicPlayer {
    val state: StateFlow<PlayerUiState>
    fun playList(tracks: List<QueueTrack>, start: Int, source: QueueSource? = null)
    fun playNow(track: QueueTrack)
    fun enqueue(track: QueueTrack)
    fun jumpTo(index: Int)
    fun next()
    fun previous()
    fun removeAt(index: Int)
    fun move(from: Int, to: Int)
    fun clearManual()
    fun playlistItemsAdded(playlistId: String, tracks: List<QueueTrack>)
    fun play()
    fun pause()
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun dismissNotice()
}
