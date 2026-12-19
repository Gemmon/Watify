package app.watify.ui.track

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.tracks.PeaksRepository
import app.watify.data.tracks.TrackStatus
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeMusicPlayer
import app.watify.ui.testing.FakeMusicPlayer.Call
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.qt
import app.watify.ui.testing.rec
import app.watify.ui.testing.t
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** PL1–PL5, PN1–PN10 i PN11–PN13 (etap 7) w docs/mobile-spec.md (PL6–PL16 zastąpione przez PN; link — silnik, EN). */
@OptIn(ExperimentalCoroutinesApi::class)
class TrackViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val id = "rec-1"
    private val repo = FakeTracksRepository()
    private val player = FakeMusicPlayer()

    /** Nagranie ekranu: rec() ma durationSeconds = 60.0. */
    private val track = rec(id, title = "Moje nagranie", ownerId = "own1").copy(authorName = "Ala")

    /** Utwór kolejki odpowiadający temu nagraniu. */
    private val thisTrack = QueueTrack("u-this", id, track.title, track.ownerId, track.authorName, 60.0)
    private val other = qt("inne")

    private fun newVm() = TrackViewModel(id, repo, player, PeaksRepository { null }, FakeErrorTranslator())

    private fun TestScope.create(): TrackViewModel {
        val vm = newVm()
        advanceUntilIdle()
        return vm
    }

    /** Szczegóły wczytane (PL2). */
    private fun TestScope.ready(): TrackViewModel {
        repo.getResponses.enqueue(ApiResult.Success(track))
        return create()
    }

    private fun currentIsThis(
        status: PlaybackStatus = PlaybackStatus.Playing,
        positionMs: Long = 1_500,
        durationMs: Long? = 60_000,
    ) = PlayerUiState(
        queue = QueueState(listOf(other, thisTrack), 1),
        status = status,
        positionMs = positionMs,
        durationMs = durationMs,
    )

    private fun currentIsOther() = PlayerUiState(
        queue = QueueState(listOf(other, thisTrack), 0),
        status = PlaybackStatus.Playing,
        positionMs = 7_000,
        durationMs = 100_000,
    )

    private fun QueueTrack.assertIsTrack() {
        assertEquals(this@TrackViewModelTest.id, this.id)
        assertEquals(track.title, title)
        assertEquals(track.ownerId, ownerId)
        assertEquals(track.authorName, ownerName)
        assertEquals(track.durationSeconds, durationSeconds)
    }

    // --- PL1–PL5 ---

    @Test
    fun `PL1 utworzenie VM laduje szczegoly`() = runTest {
        repo.getResponses.enqueueGate()
        val vm = create()
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(id), repo.getCalls)
    }

    @Test
    fun `PL2 sukces get bez streamLink i bez wywolan playera`() = runTest {
        val vm = ready()
        val s = vm.uiState.value
        assertEquals(track, s.track)
        assertFalse(s.isLoading)
        assertTrue(repo.streamLinkCalls.isEmpty())
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PL3 404 ustawia notFound`() = runTest {
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Http(404, "{\"detail\":\"Track not found\"}")))
        val vm = create()
        val s = vm.uiState.value
        assertTrue(s.notFound)
        assertFalse(s.isLoading)
        assertNull(s.error)
        assertTrue(repo.streamLinkCalls.isEmpty())
    }

    @Test
    fun `PL4 inna porazka ustawia error`() = runTest {
        val f = ApiFailure.Network
        repo.getResponses.enqueue(ApiResult.Failure(f))
        val vm = create()
        val s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)
        assertFalse(s.notFound)
    }

    @Test
    fun `PL4 porazka Http 500 ustawia error a nie notFound`() = runTest {
        val f = ApiFailure.Http(500, null)
        repo.getResponses.enqueue(ApiResult.Failure(f))
        val vm = create()
        assertEquals(t(f), vm.uiState.value.error)
        assertFalse(vm.uiState.value.notFound)
    }

    @Test
    fun `PL5 retry po bledzie laduje ponownie`() = runTest {
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()

        val getGate = repo.getResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(id, id), repo.getCalls)

        getGate.complete(ApiResult.Success(track))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(track, s.track)
        assertFalse(s.isLoading)
        assertTrue(repo.streamLinkCalls.isEmpty())
        assertTrue(player.calls.isEmpty())
    }

    // --- PN1–PN10 ---

    @Test
    fun `PN1 wejscie na ekran gdy gra inny utwor nie wola playera`() = runTest {
        player.state.value = currentIsOther()
        val vm = ready()
        assertTrue(player.calls.isEmpty())
        assertFalse(vm.uiState.value.playback.isCurrent)
        assertEquals(currentIsOther(), player.state.value)
    }

    @Test
    fun `PN2 onPlayPause gdy nagranie nie jest biezace wola playNow`() = runTest {
        player.state.value = currentIsOther()
        val vm = ready()
        vm.onPlayPause()
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlayNow
        call.track.assertIsTrack()
    }

    @Test
    fun `PN2 onPlayPause przy pustej kolejce wola playNow`() = runTest {
        val vm = ready()
        vm.onPlayPause()
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlayNow
        call.track.assertIsTrack()
    }

    @Test
    fun `PN3 onPlayPause gdy biezace wola togglePlayPause`() = runTest {
        player.state.value = currentIsThis()
        val vm = ready()
        vm.onPlayPause()
        advanceUntilIdle()
        player.state.value = currentIsThis(status = PlaybackStatus.Paused)
        advanceUntilIdle()
        vm.onPlayPause()
        advanceUntilIdle()
        assertEquals(listOf(Call.TogglePlayPause, Call.TogglePlayPause), player.calls)
    }

    @Test
    fun `PN4 onPlayPause bez wczytanego nagrania nic nie robi`() = runTest {
        repo.getResponses.enqueueGate()
        val vm = create()
        vm.onPlayPause()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN4 onPlayPause po bledzie ladowania nic nie robi`() = runTest {
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()
        vm.onPlayPause()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN5 playback ze stanu playera gdy nagranie biezace`() = runTest {
        val vm = ready()
        player.state.value = currentIsThis()
        advanceUntilIdle()
        assertEquals(
            PlaybackUi(
                isCurrent = true,
                status = PlaybackStatus.Playing,
                positionMs = 1_500,
                durationMs = 60_000,
                isActive = true,
                isPreparing = false,
                canSeek = true,
                // PN11 (etap 7): bieżące → canPrevious; thisTrack jest ostatni w kolejce → brak następnego.
                canPrevious = true,
                canNext = currentIsThis().hasNext, // = false
            ),
            vm.uiState.value.playback,
        )
    }

    @Test
    fun `PN5 playback sledzi zmiany stanu playera`() = runTest {
        val vm = ready()
        player.state.value = currentIsThis(status = PlaybackStatus.Paused, positionMs = 30_000)
        advanceUntilIdle()
        var p = vm.uiState.value.playback
        assertTrue(p.isCurrent)
        assertEquals(PlaybackStatus.Paused, p.status)
        assertEquals(30_000L, p.positionMs)
        assertFalse(p.isActive)
        assertTrue(p.canSeek)

        player.state.value = currentIsThis(status = PlaybackStatus.Paused).copy(isPreparing = true)
        advanceUntilIdle()
        p = vm.uiState.value.playback
        assertTrue(p.isPreparing)
        assertTrue(p.isActive)
    }

    @Test
    fun `PN6 playback gdy biezacy jest inny`() = runTest {
        player.state.value = currentIsOther()
        val vm = ready()
        assertEquals(
            PlaybackUi(
                isCurrent = false,
                status = PlaybackStatus.Idle,
                positionMs = 0,
                durationMs = 60_000,
                isActive = false,
                isPreparing = false,
                canSeek = false,
                // PN11 (etap 7): nie bieżące → oba false (choć kolejka ma następny: thisTrack po `other`).
                canPrevious = false,
                canNext = false,
            ),
            vm.uiState.value.playback,
        )
    }

    @Test
    fun `PN6 przejscie z biezacego na inny`() = runTest {
        player.state.value = currentIsThis()
        val vm = ready()
        assertTrue(vm.uiState.value.playback.isCurrent)
        player.state.value = currentIsOther()
        advanceUntilIdle()
        val p = vm.uiState.value.playback
        assertFalse(p.isCurrent)
        assertEquals(PlaybackStatus.Idle, p.status)
        assertEquals(0L, p.positionMs)
        assertEquals(60_000L, p.durationMs)
        assertFalse(p.canSeek)
        assertFalse(p.isActive)
    }

    @Test
    fun `PN7 onSeek gdy biezace przyciete do zakresu`() = runTest {
        player.state.value = currentIsThis(durationMs = 60_000)
        val vm = ready()
        vm.onSeek(30_000)
        vm.onSeek(-5)
        vm.onSeek(10_000_000)
        advanceUntilIdle()
        assertEquals(listOf(Call.SeekTo(30_000), Call.SeekTo(0), Call.SeekTo(60_000)), player.calls)
    }

    @Test
    fun `PN8 onSeek gdy nie biezace nic nie robi`() = runTest {
        player.state.value = currentIsOther()
        val vm = ready()
        vm.onSeek(10_000)
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN9 onEnqueue z wczytanym nagraniem`() = runTest {
        player.state.value = currentIsOther()
        val vm = ready()
        vm.onEnqueue()
        advanceUntilIdle()
        val call = player.calls.single() as Call.Enqueue
        call.track.assertIsTrack()
    }

    @Test
    fun `PN9 onEnqueue bez nagrania nic nie robi`() = runTest {
        repo.getResponses.enqueueGate()
        val vm = create()
        vm.onEnqueue()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN10 wyczyszczenie VM nie wola playera`() = runTest {
        player.state.value = currentIsThis()
        repo.getResponses.enqueue(ApiResult.Success(track))
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = newVm() as T
        }
        ViewModelProvider(store, factory)[TrackViewModel::class.java]
        advanceUntilIdle()

        store.clear()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    // --- PN11–PN13 (etap 7) ---

    /** Bieżące to nagranie, a po nim jest jeszcze `other` (hasNext). */
    private fun currentIsThisWithNext() = PlayerUiState(
        queue = QueueState(listOf(thisTrack, other), 0),
        status = PlaybackStatus.Playing,
        positionMs = 1_500,
        durationMs = 60_000,
    )

    /** Bieżący jest inny utwór, a po nim jest jeszcze to nagranie (hasNext). */
    private fun currentIsOtherWithNext() = currentIsOther()

    @Test
    fun `PN11 biezace z nastepnym oba przyciski aktywne`() = runTest {
        val state = currentIsThisWithNext()
        assertTrue(state.hasNext)
        player.state.value = state
        val vm = ready()
        val p = vm.uiState.value.playback
        assertTrue(p.isCurrent)
        assertTrue(p.canPrevious)
        assertTrue(p.canNext)
    }

    @Test
    fun `PN11 biezace ostatnie w kolejce canPrevious bez canNext`() = runTest {
        val state = currentIsThis()
        assertFalse(state.hasNext)
        player.state.value = state
        val vm = ready()
        val p = vm.uiState.value.playback
        assertTrue(p.isCurrent)
        assertTrue(p.canPrevious)
        assertFalse(p.canNext)
    }

    @Test
    fun `PN11 nie biezace oba false nawet gdy kolejka ma nastepny`() = runTest {
        val state = currentIsOtherWithNext()
        assertTrue(state.hasNext)
        player.state.value = state
        val vm = ready()
        val p = vm.uiState.value.playback
        assertFalse(p.isCurrent)
        assertFalse(p.canPrevious)
        assertFalse(p.canNext)
    }

    @Test
    fun `PN11 pusta kolejka oba false`() = runTest {
        val vm = ready()
        val p = vm.uiState.value.playback
        assertFalse(p.canPrevious)
        assertFalse(p.canNext)
    }

    @Test
    fun `PN11 przyciski sledza zmiany stanu playera`() = runTest {
        val vm = ready()
        player.state.value = currentIsThisWithNext()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.playback.canPrevious)
        assertTrue(vm.uiState.value.playback.canNext)

        // Ten sam utwór bieżący, ale kolejka bez następnego.
        player.state.value = currentIsThis()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.playback.canPrevious)
        assertFalse(vm.uiState.value.playback.canNext)

        // Bieżący przeszedł na inny utwór.
        player.state.value = currentIsOther()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.playback.canPrevious)
        assertFalse(vm.uiState.value.playback.canNext)
    }

    @Test
    fun `PN12 onPrevious gdy biezace wola previous`() = runTest {
        player.state.value = currentIsThis()
        val vm = ready()
        vm.onPrevious()
        advanceUntilIdle()
        assertEquals(listOf(Call.Previous), player.calls)
    }

    @Test
    fun `PN12 onPrevious gdy biezace i pierwsze w kolejce tez wola previous`() = runTest {
        // „Poprzednie zawsze działa dla bieżącego” — cofa na początek, gdy nie ma poprzedniego.
        val state = currentIsThisWithNext()
        assertFalse(state.hasPrev)
        player.state.value = state
        val vm = ready()
        vm.onPrevious()
        advanceUntilIdle()
        assertEquals(listOf(Call.Previous), player.calls)
    }

    @Test
    fun `PN12 onPrevious gdy nie biezace nic nie robi`() = runTest {
        player.state.value = currentIsOther()
        val vm = ready()
        vm.onPrevious()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN12 onPrevious przy pustej kolejce nic nie robi`() = runTest {
        val vm = ready()
        vm.onPrevious()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN13 onNext gdy biezace z nastepnym wola next`() = runTest {
        player.state.value = currentIsThisWithNext()
        val vm = ready()
        vm.onNext()
        advanceUntilIdle()
        assertEquals(listOf(Call.Next), player.calls)
    }

    @Test
    fun `PN13 onNext gdy biezace bez nastepnego nic nie robi`() = runTest {
        player.state.value = currentIsThis()
        val vm = ready()
        vm.onNext()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN13 onNext gdy nie biezace nic nie robi nawet z nastepnym w kolejce`() = runTest {
        player.state.value = currentIsOtherWithNext()
        val vm = ready()
        vm.onNext()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `PN13 onNext przy pustej kolejce nic nie robi`() = runTest {
        val vm = ready()
        vm.onNext()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    // --- T7: a track without audio to play ---

    @Test
    fun `T7 a rejected track cannot be played or queued`() = runTest {
        repo.getResponses.enqueue(ApiResult.Success(track.copy(status = TrackStatus.Rejected)))
        val vm = create()
        assertFalse(vm.uiState.value.playback.canPlay)
        vm.onPlayPause()
        vm.onEnqueue()
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `T7 a ready track can be played`() = runTest {
        repo.getResponses.enqueue(ApiResult.Success(track.copy(status = TrackStatus.Ready)))
        assertTrue(create().uiState.value.playback.canPlay)
    }

    @Test
    fun `T7 a track in processing is read again until it can be played`() = runTest {
        repo.getResponses.enqueue(ApiResult.Success(track.copy(status = TrackStatus.Processing)))
        repo.getResponses.enqueue(ApiResult.Success(track.copy(status = TrackStatus.Processing)))
        repo.getResponses.enqueue(ApiResult.Success(track.copy(status = TrackStatus.Ready)))
        val vm = create()
        assertEquals(3, repo.getCalls.size)
        assertTrue(vm.uiState.value.playback.canPlay)
    }
}
