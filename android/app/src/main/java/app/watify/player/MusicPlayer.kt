package app.watify.player

import app.watify.player.queue.EMPTY_QUEUE
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.player.queue.current as queueCurrent
import app.watify.player.queue.next as queueNext
import app.watify.player.queue.prev as queuePrev
import kotlinx.coroutines.flow.StateFlow

// The player as the screens see it.

enum class PlaybackStatus { Idle, Buffering, Playing, Paused, Ended, Error }

data class PlayerUiState(
    val queue: QueueState = EMPTY_QUEUE,
    val manual: Set<String> = emptySet(),
    val source: QueueSource? = null,
    /** Idle means there is no current track. A current track without a loaded link is Paused. */
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val positionMs: Long = 0,
    /** From the player when it knows, else the length of the current track; null without one. */
    val durationMs: Long? = null,
    /** Trwa pobieranie podpisanego linku. */
    val isPreparing: Boolean = false,
    /** A message to show in a snackbar; null for none. */
    val notice: String? = null,
) {
    val current: QueueTrack? get() = queueCurrent(queue)

    /** The user wants music: Playing, Buffering or isPreparing. */
    val isActive: Boolean
        get() = status == PlaybackStatus.Playing || status == PlaybackStatus.Buffering || isPreparing

    val hasNext: Boolean get() = queueNext(queue) != null
    val hasPrev: Boolean get() = queuePrev(queue) != null
}

/** The only player of the app, in the service; view models know just this interface. */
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
