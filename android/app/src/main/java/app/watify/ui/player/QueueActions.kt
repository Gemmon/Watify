package app.watify.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.watify.player.PlayerUiState
import app.watify.data.tracks.TracksRepository
import app.watify.player.queue.QueueSource

// Parts of the player that several screens share.

/**
 * Shows a message of the player in the snackbar above the player bar; screens call it for example
 * after "Add to queue". Does nothing in previews.
 */
val LocalPlayerMessages = staticCompositionLocalOf<(String) -> Unit> { {} }

/** The track in the player, for marking it in lists. */
data class CurrentTrack(val id: String, val isPlaying: Boolean)

/**
 * The current track of the queue, for marking it in lists. Follows only the track and whether it plays,
 * not the position, so a list is not drawn again twice a second. null without a [player] (previews).
 */
@Composable
fun currentTrack(player: PlayerViewModel?): CurrentTrack? {
    if (player == null) return null
    val flow = remember(player) { player.state.map(::currentTrackOf).distinctUntilChanged() }
    val initial = remember(player) { currentTrackOf(player.state.value) }
    val current by flow.collectAsStateWithLifecycle(initialValue = initial)
    return current
}

private fun currentTrackOf(state: PlayerUiState): CurrentTrack? = state.current?.let { CurrentTrack(it.id, state.isActive) }

/** Whether the playlist is what the player plays (true) or has paused (false); null when it is neither. */
fun playlistPlayback(state: PlayerUiState, playlistId: String): Boolean? =
    if (state.current != null && state.source == QueueSource.Playlist(playlistId)) state.isActive else null

/**
 * Like [playlistPlayback] for a list without an id, such as the likes: it is in the player when the queue
 * holds its tracks from the first one on, not counting those added by hand. The queue may be shorter than
 * a list that has loaded more since, but not than its first page, or one track would count as the list.
 */
fun listPlayback(state: PlayerUiState, trackIds: List<String>): Boolean? {
    if (state.current == null || state.source != null) return null
    val queued = state.queue.items.filter { it.uid !in state.manual }.map { it.id }
    val firstPage = minOf(trackIds.size, TracksRepository.PAGE_SIZE)
    val isList = queued.isNotEmpty() && queued.size >= firstPage && queued == trackIds.take(queued.size)
    return if (isList) state.isActive else null
}

/** [listPlayback] as state, again without the position. */
@Composable
fun rememberListPlayback(player: PlayerViewModel, trackIds: List<String>): Boolean? {
    val flow = remember(player, trackIds) {
        player.state.map { listPlayback(it, trackIds) }.distinctUntilChanged()
    }
    val initial = remember(player, trackIds) { listPlayback(player.state.value, trackIds) }
    val playback by flow.collectAsStateWithLifecycle(initialValue = initial)
    return playback
}

/** [playlistPlayback] as state, again without the position. */
@Composable
fun rememberPlaylistPlayback(player: PlayerViewModel, playlistId: String): Boolean? {
    val flow = remember(player, playlistId) {
        player.state.map { playlistPlayback(it, playlistId) }.distinctUntilChanged()
    }
    val initial = remember(player, playlistId) { playlistPlayback(player.state.value, playlistId) }
    val playback by flow.collectAsStateWithLifecycle(initialValue = initial)
    return playback
}
