package app.watify.player

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.tracks.PeaksRepository
import app.watify.data.tracks.StreamLink
import app.watify.player.queue.QueueTrack
import app.watify.ui.testing.FakeClock
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeLowLevelPlayer
import app.watify.ui.testing.FakePlayerStateStore
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.qt
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rule P8 of docs/mobile/android-contract.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class TrackPreloaderTest {
    private val repo = FakeTracksRepository()
    private val low = FakeLowLevelPlayer()
    private val clock = FakeClock()
    private val audio = mutableListOf<String>()
    private val a = qt("a")
    private val b = qt("b")
    private val c = qt("c")

    private fun link(url: String, minutes: Int = 60) = StreamLink(url, clock.now + minutes * 60_000L)

    private fun TestScope.preloader() = TrackPreloader(
        repo, PeaksRepository { null }, clock, backgroundScope, audio = { id, url -> audio += "$id $url" }, cover = {},
    )

    /** Plays [tracks] from [start]; the link of the current track is "now", of the next one "next". */
    private fun TestScope.playing(preloader: TrackPreloader, tracks: List<QueueTrack>, start: Int = 0): PlaybackEngine {
        val engine = PlaybackEngine(
            low, repo, FakePlayerStateStore(), FakeErrorTranslator(), clock, backgroundScope, preloader = preloader,
        )
        repo.streamLinkResponses.succeed(link("now"))
        repo.streamLinkResponses.succeed(link("next"))
        engine.playList(tracks, start)
        runCurrent()
        low.emitPlaying()
        runCurrent()
        return engine
    }

    @Test
    fun `the next track is prepared once the current one plays`() = runTest {
        playing(preloader(), listOf(a, b, c))
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)
        assertEquals(listOf("${b.id} next"), audio)
        assertEquals(listOf(a.id, b.id), repo.getCalls)
    }

    @Test
    fun `next plays a prepared track without asking and without a pause`() = runTest {
        val engine = playing(preloader(), listOf(a, b))
        val asked = repo.streamLinkCalls.size
        val mark = low.calls.size
        engine.next()
        assertEquals(listOf("load(next,0,true)"), low.calls.drop(mark))
        assertFalse(engine.state.value.isPreparing)
        runCurrent()
        assertEquals(asked, repo.streamLinkCalls.size)
    }

    @Test
    fun `previous uses the link of the track that played`() = runTest {
        // After a natural end the track stays in the history.
        val engine = playing(preloader(), listOf(a, b))
        low.emitEnded()
        runCurrent()
        low.emitPlaying()
        low.position = 0
        val mark = low.calls.size
        engine.previous()
        assertEquals(listOf("load(now,0,true)"), low.calls.drop(mark))
    }

    @Test
    fun `an old link is not used`() = runTest {
        val preloader = preloader()
        preloader.remember("x", link("old", minutes = 10))
        assertNull(preloader.link("x"))
        preloader.remember("x", link("good", minutes = 11))
        assertEquals("good", preloader.link("x")?.url)
    }

    @Test
    fun `a prepared link that fails is replaced by a new one`() = runTest {
        val engine = playing(preloader(), listOf(a, b))
        engine.next()
        runCurrent()
        repo.streamLinkResponses.succeed(link("fresh"))
        low.emitError()
        runCurrent()
        assertEquals("load(fresh,0,true)", low.calls.last())
    }

    @Test
    fun `a failure to prepare stays silent and next asks again`() = runTest {
        val preloader = preloader()
        repo.streamLinkResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        preloader.prepare("a", "b", null)
        runCurrent()
        assertNull(preloader.link("b"))
        assertTrue(audio.isEmpty())
    }

    @Test
    fun `after a network failure it asks again`() = runTest {
        val preloader = preloader()
        repo.streamLinkResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        repo.streamLinkResponses.succeed(link("second"))
        preloader.prepare("a", "b", null)
        advanceTimeBy(2_001)
        assertEquals("second", preloader.link("b")?.url)
    }

    @Test
    fun `clear drops everything`() = runTest {
        val preloader = preloader()
        repo.getResponses.succeed(rec("a"))
        preloader.prepare("a", null, null)
        runCurrent()
        preloader.remember("a", link("u"))
        assertEquals("a", preloader.known("a")?.id)
        preloader.clear()
        assertNull(preloader.known("a"))
        assertNull(preloader.link("a"))
    }
}
