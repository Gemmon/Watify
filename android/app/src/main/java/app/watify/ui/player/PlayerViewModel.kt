package app.watify.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.recordings.Recording
import app.watify.player.MusicPlayer
import app.watify.player.PlayerUiState
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueTrack
import app.watify.player.queue.trackFrom
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

// PV, LQ, PQ, AQ1–AQ2 w docs/mobile-spec.md (etap 6).

data class QueueRow(val index: Int, val track: QueueTrack, val isManual: Boolean)

data class QueueSections(
    val current: QueueRow?,
    val upcoming: List<QueueRow>,
    val played: List<QueueRow>,
    /** PV1': ręcznie dodane wśród nadchodzących (bieżący i historia się nie liczą). */
    val manualCount: Int,
)

/** PV1'–PV4. */
fun queueSections(state: PlayerUiState): QueueSections {
    val index = state.queue.index
    val rows = state.queue.items.mapIndexed { i, t -> QueueRow(i, t, t.uid in state.manual) }
    val current = if (index >= 0) rows.getOrNull(index) else null
    val upcoming = rows.filter { it.index > index }
    val played = if (index >= 0) rows.filter { it.index < index } else emptyList()
    val manualCount = upcoming.count { it.isManual }
    return QueueSections(current, upcoming, played, manualCount)
}

/** RT1: co robi dotknięcie wiersza utworu. */
enum class RowTap { Play, OpenPlayer }

/** RT1: bieżący utwór → otwarcie odtwarzacza; każdy inny (także bez bieżącego) → odtworzenie. */
fun rowTap(currentId: String?, tappedId: String): RowTap =
    if (currentId == tappedId) RowTap.OpenPlayer else RowTap.Play

/** Jeden na Activity: mini-odtwarzacz, arkusz kolejki, Play na listach i playliście. */
class PlayerViewModel(private val player: MusicPlayer) : ViewModel() {
    val state: StateFlow<PlayerUiState> = player.state

    val sections: StateFlow<QueueSections> = player.state
        .map(::queueSections)
        .stateIn(viewModelScope, SharingStarted.Eagerly, queueSections(player.state.value))

    /** LQ1–LQ2: wszystkie wczytane elementy listy, start od [index]. */
    fun playFromList(items: List<Recording>, index: Int) {
        if (index !in items.indices) return
        player.playList(items.map { trackFrom(it) }, index, null)
    }

    /** LQ3. */
    fun enqueue(recording: Recording) {
        player.enqueue(trackFrom(recording))
    }

    /** PQ1–PQ3. [entryIndex] = indeks w `playlist.items`; null = od pierwszego wpisu z nagraniem. */
    fun playPlaylist(playlist: Playlist, entryIndex: Int? = null) {
        val available = playlist.items.withIndex().mapNotNull { (i, e) -> e.recording?.let { i to it } }
        if (available.isEmpty()) return
        val start = if (entryIndex == null) {
            0
        } else {
            available.indexOfFirst { it.first == entryIndex }.takeIf { it >= 0 } ?: return
        }
        player.playList(available.map { trackFrom(it.second) }, start, QueueSource.Playlist(playlist.id))
    }

    /** AQ1–AQ2. */
    fun onPlaylistItemAdded(playlistId: String, entry: PlaylistEntry) {
        val recording = entry.recording ?: return
        player.playlistItemsAdded(playlistId, listOf(trackFrom(recording)))
    }

    /** RT2–RT4: dotknięcie wiersza listy. */
    fun onRowTap(items: List<Recording>, index: Int, openPlayer: (String) -> Unit) {
        val recording = items.getOrNull(index) ?: return // RT4
        when (rowTap(player.state.value.current?.id, recording.id)) {
            RowTap.OpenPlayer -> openPlayer(recording.id) // RT3
            RowTap.Play -> playFromList(items, index) // RT2
        }
    }

    /** RT5–RT7: dotknięcie wpisu playlisty ([entryIndex] w `playlist.items`). */
    fun onPlaylistEntryTap(playlist: Playlist, entryIndex: Int, openPlayer: (String) -> Unit) {
        val recording = playlist.items.getOrNull(entryIndex)?.recording ?: return // RT7
        when (rowTap(player.state.value.current?.id, recording.id)) {
            RowTap.OpenPlayer -> openPlayer(recording.id) // RT6
            RowTap.Play -> playPlaylist(playlist, entryIndex) // RT5
        }
    }

    fun togglePlayPause() = player.togglePlayPause()
    fun next() = player.next()
    fun previous() = player.previous()
    fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    fun jumpTo(index: Int) = player.jumpTo(index)
    /** PV7q: tylko nadchodzące (bez bieżącego i historii). */
    fun removeAt(index: Int) {
        val q = player.state.value.queue
        if (index <= currentIndex() || index >= q.items.size) return
        player.removeAt(index)
    }

    /** PV5': tylko w obrębie nadchodzących — nie przekracza bieżącego. */
    fun moveUp(index: Int) {
        val q = player.state.value.queue
        if (index - 1 <= currentIndex() || index >= q.items.size) return
        player.move(index, index - 1)
    }

    /** PV5a: tylko w obrębie nadchodzących; ostatni — nic. */
    fun moveDown(index: Int) {
        val q = player.state.value.queue
        if (index <= currentIndex() || index >= q.items.size - 1) return
        player.move(index, index + 1)
    }

    /** Indeks bieżącego (-1, gdy brak albo poza zakresem). */
    private fun currentIndex(): Int {
        val q = player.state.value.queue
        return if (q.index in q.items.indices) q.index else -1
    }

    fun clearManual() = player.clearManual()
    fun dismissNotice() = player.dismissNotice()
}
