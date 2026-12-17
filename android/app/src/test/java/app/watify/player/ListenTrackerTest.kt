package app.watify.player

import app.watify.player.queue.QueueTrack
import app.watify.ui.testing.FakeClock
import app.watify.ui.testing.qt
import org.junit.Assert.assertEquals
import org.junit.Test

/** Playback turned into listens: E1, E2, E3 and E7. */
class ListenTrackerTest {
    private val clock = FakeClock()
    private val sink = RecordingSink()
    private val tracker = ListenTracker(sink, clock)

    @Test
    fun `a listen opens once with one start`() {
        tracker.playing(A, 1_500)
        clock.now += 1_000
        tracker.playing(A, 2_500)
        assertEquals(listOf("start jan rA 1500"), sink.events)
    }

    @Test
    fun `pausing and resuming do not open another listen`() {
        tracker.playing(A, 0)
        clock.now += 5_000
        tracker.paused()
        clock.now += 60_000
        tracker.playing(A, 5_000)
        clock.now += 2_000
        tracker.end(ListenEnd.Stop, 7_000)
        assertEquals(listOf("start jan rA 0", "end jan rA 7000 played 7000 Stop"), sink.events)
    }

    @Test
    fun `seeking adds nothing to the played time`() {
        tracker.playing(A, 0)
        clock.now += 3_000
        tracker.playing(A, 90_000)
        clock.now += 4_000
        tracker.end(ListenEnd.Complete, 94_000)
        assertEquals(listOf("start jan rA 0", "end jan rA 94000 played 7000 Complete"), sink.events)
    }

    @Test
    fun `a listen closes once`() {
        tracker.playing(A, 0)
        tracker.end(ListenEnd.Skip, 10)
        tracker.end(ListenEnd.Stop, 10)
        assertEquals(2, sink.events.size)
    }

    @Test
    fun `the next track has its own listen and its own time`() {
        tracker.playing(A, 0)
        clock.now += 10_000
        tracker.end(ListenEnd.Skip, 10_000)
        clock.now += 500
        tracker.playing(B, 0)
        clock.now += 2_000
        tracker.end(ListenEnd.Complete, 2_000)
        assertEquals(
            listOf(
                "start jan rA 0", "end jan rA 10000 played 10000 Skip",
                "start jan rB 0", "end jan rB 2000 played 2000 Complete",
            ),
            sink.events,
        )
    }

    @Test
    fun `the same track played again after its end is a new listen`() {
        tracker.playing(A, 0)
        tracker.end(ListenEnd.Complete, 100)
        tracker.playing(A, 0)
        assertEquals(2, sink.events.count { it.startsWith("start") })
    }

    @Test
    fun `a guest makes no events`() {
        sink.user = null
        tracker.playing(A, 0)
        clock.now += 1_000
        tracker.paused()
        tracker.end(ListenEnd.Stop, 1_000)
        assertEquals(emptyList<String>(), sink.events)
    }

    @Test
    fun `at another speed the time listened is track time`() {
        tracker.speedChanged(2f)
        tracker.playing(A, 0)
        clock.now += 5_000 // ten seconds of the track
        tracker.speedChanged(0.5f)
        clock.now += 4_000 // two seconds of the track
        tracker.paused()
        clock.now += 60_000 // paused: nothing counts
        tracker.speedChanged(1f)
        tracker.playing(A, 12_000)
        clock.now += 1_000
        tracker.end(ListenEnd.Stop, 13_000)
        assertEquals(listOf("start jan rA 0", "end jan rA 13000 played 13000 Stop"), sink.events)
    }

    private class RecordingSink : ListenSink {
        var user: String? = "jan"
        val events = mutableListOf<String>()
        override fun userId(): String? = user
        override fun start(userId: String, track: QueueTrack, positionMs: Long) {
            events += "start $userId ${track.id} $positionMs"
        }
        override fun end(userId: String, track: QueueTrack, positionMs: Long, listenedMs: Long, reason: ListenEnd) {
            events += "end $userId ${track.id} $positionMs played $listenedMs $reason"
        }
    }

    private companion object {
        val A = qt("A")
        val B = qt("B")
    }
}
