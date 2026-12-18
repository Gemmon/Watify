package app.watify.ui.player

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.tracks.Track
import app.watify.player.MusicPlayer
import app.watify.player.PlayerUiState
import app.watify.player.queue.ListenSource
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueTrack
import app.watify.player.queue.playList
import app.watify.player.queue.trackFrom
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class QueueRow(val index: Int, val track: QueueTrack, val isManual: Boolean)

data class QueueSections(
    val current: QueueRow?,
    val upcoming: List<QueueRow>,
    val played: List<QueueRow>,
    /** Added by the user and still to come. */
    val manualCount: Int,
)

fun queueSections(state: PlayerUiState): QueueSections {
    val index = state.queue.index
    val rows = state.queue.items.mapIndexed { i, t -> QueueRow(i, t, t.uid in state.manual) }
    val current = if (index >= 0) rows.getOrNull(index) else null
    val upcoming = rows.filter { it.index > index }
    val played = if (index >= 0) rows.filter { it.index < index } else emptyList()
    val manualCount = upcoming.count { it.isManual }
    return QueueSections(current, upcoming, played, manualCount)
}

/** What a tap on the row of a track does. */
enum class RowTap { Play, OpenPlayer }

/** The current track opens the player; any other one plays. */
fun rowTap(currentId: String?, tappedId: String): RowTap =
    if (currentId == tappedId) RowTap.OpenPlayer else RowTap.Play

/** One per activity: the player bar, the queue, and playing from lists and playlists. */
class PlayerViewModel(private val player: MusicPlayer) : ViewModel() {
    val state: StateFlow<PlayerUiState> = player.state

    val sections: StateFlow<QueueSections> = player.state
        .map(::queueSections)
        .stateIn(viewModelScope, SharingStarted.Eagerly, queueSections(player.state.value))

    /** Plays the loaded part of a list from [index]. [listenSource] goes into the listen events. */
    fun playFromList(items: List<Track>, index: Int, listenSource: String) {
        if (index !in items.indices) return
        player.playList(items.map { trackFrom(it, listenSource = listenSource) }, index, null)
    }

    fun enqueue(track: Track, listenSource: String) {
        player.enqueue(trackFrom(track, listenSource = listenSource))
    }

    /** Plays a playlist; [startIndex] counts in [entries], not in positions of the API. */
    fun playPlaylist(playlistId: String, entries: List<PlaylistEntry>, startIndex: Int = 0) {
        if (startIndex !in entries.indices) return
        player.playList(entries.map { playlistTrack(it.track) }, startIndex, QueueSource.Playlist(playlistId))
    }

    /** A queue played from this playlist gets the new track at its end. */
    fun onPlaylistItemAdded(playlistId: String, track: Track) {
        player.playlistItemsAdded(playlistId, listOf(playlistTrack(track)))
    }

    private fun playlistTrack(track: Track) = trackFrom(track, listenSource = ListenSource.PLAYLIST)

    fun onRowTap(items: List<Track>, index: Int, listenSource: String, openPlayer: (String) -> Unit) {
        val track = items.getOrNull(index) ?: return
        when (rowTap(player.state.value.current?.id, track.id)) {
            RowTap.OpenPlayer -> openPlayer(track.id)
            RowTap.Play -> playFromList(items, index, listenSource)
        }
    }

    fun onPlaylistEntryTap(
        playlistId: String,
        entries: List<PlaylistEntry>,
        index: Int,
        openPlayer: (String) -> Unit,
    ) {
        val track = entries.getOrNull(index)?.track ?: return
        when (rowTap(player.state.value.current?.id, track.id)) {
            RowTap.OpenPlayer -> openPlayer(track.id)
            RowTap.Play -> playPlaylist(playlistId, entries, index)
        }
    }

    fun togglePlayPause() = player.togglePlayPause()
    fun next() = player.next()
    fun previous() = player.previous()
    fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    fun jumpTo(index: Int) = player.jumpTo(index)
    /** Every entry of a track that is gone (its owner deleted it, #122), the current one too. */
    fun removeTrack(trackId: String) {
        val items = player.state.value.queue.items
        // From the end, so the indexes not yet removed stay right.
        for (index in items.indices.reversed()) {
            if (items[index].id == trackId) player.removeAt(index)
        }
    }

    /** Only upcoming tracks, not the current one or the history. */
    fun removeAt(index: Int) {
        val q = player.state.value.queue
        if (index <= currentIndex() || index >= q.items.size) return
        player.removeAt(index)
    }

    /** Only among the upcoming tracks, never past the current one. */
    fun moveUp(index: Int) {
        val q = player.state.value.queue
        if (index - 1 <= currentIndex() || index >= q.items.size) return
        player.move(index, index - 1)
    }

    /** Only among the upcoming tracks; does nothing for the last one. */
    fun moveDown(index: Int) {
        val q = player.state.value.queue
        if (index <= currentIndex() || index >= q.items.size - 1) return
        player.move(index, index + 1)
    }

    /**
     * Puts a dragged track in the place of another one. Both are found by their uid: the queue may have
     * moved on during the drag. Only among the upcoming tracks, like [moveUp] and [moveDown].
     */
    fun moveTo(uid: String, targetUid: String) {
        val items = player.state.value.queue.items
        val from = items.indexOfFirst { it.uid == uid }
        val to = items.indexOfFirst { it.uid == targetUid }
        if (from == to || from <= currentIndex() || to <= currentIndex()) return
        player.move(from, to)
    }

    /** The current index; -1 when there is none or it is out of range. */
    private fun currentIndex(): Int {
        val q = player.state.value.queue
        return if (q.index in q.items.indices) q.index else -1
    }

    fun clearManual() = player.clearManual()
    fun dismissNotice() = player.dismissNotice()
}
