package app.watify.ui.track

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.tracks.PeaksRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeMusicPlayer
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.recs
import app.watify.ui.testing.succeed
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Similar tracks, the waveform and changes by the owner. Playback is tested elsewhere. */
class TrackViewModelExtrasTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val tracks = FakeTracksRepository()

    private fun TestScope.vm(peaks: List<Float>? = null) =
        TrackViewModel("t1", tracks, FakeMusicPlayer(), PeaksRepository { peaks }, FakeErrorTranslator())
            .also { collectAll(it.uiState) }

    @Test
    fun `it shows the waveform and similar tracks`() = runTest {
        tracks.getResponses.succeed(rec("t1"))
        tracks.similarResponses.succeed(recs(0, 2))
        val state = vm(listOf(0.5f, 1f)).uiState.value
        assertEquals(listOf("t1"), tracks.similarCalls)
        assertEquals(listOf("r0", "r1"), state.similar.map { it.id })
        assertEquals(listOf(0.5f, 1f), state.peaks)
    }

    @Test
    fun `the track shows without a waveform and similar tracks`() = runTest {
        tracks.getResponses.succeed(rec("t1"))
        tracks.similarResponses.fail()
        val state = vm().uiState.value
        assertEquals("t1", state.track?.id)
        assertNull(state.error)
        assertNull(state.peaks)
        assertTrue(state.similar.isEmpty())
    }

    @Test
    fun `a change by the owner shows at once`() = runTest {
        tracks.getResponses.succeed(rec("t1"))
        val vm = vm()
        vm.onTrackChanged(rec("t1").copy(bpm = 130.0, isCorrected = true))
        assertEquals(130.0, vm.uiState.value.track?.bpm)
    }

    @Test
    fun `a known track shows at once and is read again`() = runTest {
        val gate = tracks.getResponses.enqueueGate()
        val vm = knownVm()
        assertEquals("Old", vm.uiState.value.track?.title)
        assertEquals(false, vm.uiState.value.isLoading)
        gate.complete(ApiResult.Success(rec("t1", title = "New")))
        testScheduler.runCurrent()
        assertEquals("New", vm.uiState.value.track?.title)
    }

    @Test
    fun `a known track stays when reading it again fails, but not when it is gone`() = runTest {
        tracks.getResponses.fail()
        val offline = knownVm().uiState.value
        assertEquals("Old", offline.track?.title)
        assertNull(offline.error)
        tracks.getResponses.fail(ApiFailure.Http(404, null))
        assertTrue(knownVm().uiState.value.notFound)
    }

    private fun TestScope.knownVm() = TrackViewModel(
        "t1", tracks, FakeMusicPlayer(), PeaksRepository { null }, FakeErrorTranslator(), known = { rec(it, title = "Old") },
    ).also { collectAll(it.uiState) }
}
