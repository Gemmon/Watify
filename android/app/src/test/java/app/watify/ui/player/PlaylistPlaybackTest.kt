package app.watify.ui.player

import app.watify.data.tracks.Track
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.player.queue.trackFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The round button of the playlist page (Y6). */
class PlaylistPlaybackTest {
    private val track = Track("t1", title = "Song", authorName = "Ala", durationSeconds = 60.0, createdAtMillis = 0, ownerId = "u1")
    private val queue = QueueState(listOf<QueueTrack>(trackFrom(track, uid = "q1")), 0)

    private fun state(status: PlaybackStatus, source: QueueSource? = QueueSource.Playlist("p1")) =
        PlayerUiState(queue, source = source, status = status)

    @Test
    fun `the playlist in the player plays or is paused`() {
        assertEquals(true, playlistPlayback(state(PlaybackStatus.Playing), "p1"))
        assertEquals(true, playlistPlayback(state(PlaybackStatus.Paused).copy(isPreparing = true), "p1"))
        assertEquals(false, playlistPlayback(state(PlaybackStatus.Paused), "p1"))
    }

    @Test
    fun `another playlist, another list and an empty queue are not it`() {
        assertNull(playlistPlayback(state(PlaybackStatus.Playing), "p2"))
        assertNull(playlistPlayback(state(PlaybackStatus.Playing, source = null), "p1"))
        assertNull(playlistPlayback(PlayerUiState(source = QueueSource.Playlist("p1")), "p1"))
    }

    private fun queued(vararg ids: String, manual: Set<String> = emptySet()) = PlayerUiState(
        QueueState(ids.map { trackFrom(track.copy(id = it), uid = "q-$it") }, 0),
        manual = manual,
        status = PlaybackStatus.Playing,
    )

    @Test
    fun `a list without an id is told by its tracks`() {
        assertEquals(true, listPlayback(queued("a", "b"), listOf("a", "b")))
        assertEquals(false, listPlayback(queued("a", "b").copy(status = PlaybackStatus.Paused), listOf("a", "b")))
        assertNull(listPlayback(queued("b", "a"), listOf("a", "b")))
        assertNull(listPlayback(queued("a", "b").copy(source = QueueSource.Playlist("p1")), listOf("a", "b")))
        assertNull(listPlayback(PlayerUiState(), emptyList()))
    }

    @Test
    fun `tracks added by hand do not make it another list`() {
        assertEquals(true, listPlayback(queued("a", "x", "b", manual = setOf("q-x")), listOf("a", "b")))
    }

    @Test
    fun `one track is not the list, and a list may load more while it plays`() {
        val ids = List(40) { "t$it" }
        assertNull(listPlayback(queued("t0"), ids))
        assertEquals(true, listPlayback(queued(*ids.take(20).toTypedArray()), ids))
    }
}
