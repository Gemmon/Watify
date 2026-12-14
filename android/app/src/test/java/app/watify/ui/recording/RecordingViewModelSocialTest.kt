package app.watify.ui.recording

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeMusicPlayer
import app.watify.ui.testing.FakeRecordingsRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.rec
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

/** RL1–RL7 w docs/mobile-spec.md („Scenariusze społeczności”); PS1–PS7 zastąpione przez PN (etap 6). */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordingViewModelSocialTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val id = "rec-1"
    private val repo = FakeRecordingsRepository()
    private val player = FakeMusicPlayer()

    private fun TestScope.create(): RecordingViewModel {
        val vm = RecordingViewModel(id, repo, player, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Stan po PL2: szczegóły wczytane. */
    private fun TestScope.ready(): RecordingViewModel {
        repo.getResponses.enqueue(ApiResult.Success(rec(id)))
        return create()
    }

    // --- RL — ponowne pobranie szczegółów ---

    @Test
    fun `RL1 reload pobiera szczegoly po cichu i zastepuje recording`() = runTest {
        val vm = ready()
        val playbackBefore = vm.uiState.value.playback

        val gate = repo.getResponses.enqueueGate()
        vm.reload()
        advanceUntilIdle()
        assertEquals(listOf(id, id), repo.getCalls)
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(rec(id), vm.uiState.value.recording)

        val fresh = rec(id, title = "Nowy tytuł").copy(ratingCount = 3, ratingAverage = 4.0)
        gate.complete(ApiResult.Success(fresh))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(fresh, s.recording)
        assertFalse(s.isLoading)
        assertTrue(repo.streamLinkCalls.isEmpty())
        assertTrue(player.calls.isEmpty())
        assertEquals(playbackBefore, s.playback)
    }

    @Test
    fun `RL2 porazka reload zachowuje recording i nie ustawia bledu`() = runTest {
        val vm = ready()
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Http(500, null)))
        vm.reload()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(rec(id), s.recording)
        assertNull(s.error)
        assertFalse(s.notFound)
        assertFalse(s.isLoading)
    }

    @Test
    fun `RL2 porazka 404 przy reload nie ustawia notFound`() = runTest {
        val vm = ready()
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Http(404, "{\"detail\":\"Recording not found\"}")))
        vm.reload()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(rec(id), s.recording)
        assertNull(s.error)
        assertFalse(s.notFound)
    }

    @Test
    fun `RL3 reload w trakcie pierwszego ladowania ignorowane`() = runTest {
        repo.getResponses.enqueueGate()
        val vm = create()
        vm.reload()
        advanceUntilIdle()
        assertEquals(listOf(id), repo.getCalls)
    }

    @Test
    fun `RL3 reload w trakcie innego reload ignorowane`() = runTest {
        val vm = ready()
        repo.getResponses.enqueueGate()
        vm.reload()
        advanceUntilIdle()
        vm.reload()
        advanceUntilIdle()
        assertEquals(listOf(id, id), repo.getCalls)
    }

    @Test
    fun `RL4 reload bez wczytanego nagrania ignorowane`() = runTest {
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()
        assertNull(vm.uiState.value.recording)
        vm.reload()
        advanceUntilIdle()
        assertEquals(listOf(id), repo.getCalls)
    }

    @Test
    fun `RL5 pierwsze onSessionChanged null nie pobiera`() = runTest {
        val vm = ready()
        vm.onSessionChanged(null)
        advanceUntilIdle()
        assertEquals(1, repo.getCalls.size)
    }

    @Test
    fun `RL5 pierwsze onSessionChanged z id nie pobiera`() = runTest {
        val vm = ready()
        vm.onSessionChanged("u1")
        advanceUntilIdle()
        assertEquals(1, repo.getCalls.size)
    }

    @Test
    fun `RL6 zmiana sesji wola reload`() = runTest {
        val vm = ready()
        vm.onSessionChanged(null)
        advanceUntilIdle()

        val loggedIn = rec(id).copy(myRating = 4.0, likedByMe = true)
        repo.getResponses.enqueue(ApiResult.Success(loggedIn))
        vm.onSessionChanged("u1") // null → u1
        advanceUntilIdle()
        assertEquals(2, repo.getCalls.size)
        assertEquals(loggedIn, vm.uiState.value.recording)
        assertFalse(vm.uiState.value.isLoading)

        repo.getResponses.enqueue(ApiResult.Success(rec(id)))
        vm.onSessionChanged("u2") // u1 → u2
        advanceUntilIdle()
        assertEquals(3, repo.getCalls.size)

        repo.getResponses.enqueue(ApiResult.Success(rec(id)))
        vm.onSessionChanged(null) // u2 → null
        advanceUntilIdle()
        assertEquals(4, repo.getCalls.size)
        assertTrue(repo.streamLinkCalls.isEmpty())
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `RL6 zmiana u1 na null wola reload`() = runTest {
        val vm = ready()
        vm.onSessionChanged("u1")
        advanceUntilIdle()
        repo.getResponses.enqueue(ApiResult.Success(rec(id)))
        vm.onSessionChanged(null)
        advanceUntilIdle()
        assertEquals(2, repo.getCalls.size)
    }

    @Test
    fun `RL7 ta sama wartosc sesji nic nie robi`() = runTest {
        val vm = ready()
        vm.onSessionChanged("u1")
        vm.onSessionChanged("u1")
        advanceUntilIdle()
        assertEquals(1, repo.getCalls.size)

        repo.getResponses.enqueue(ApiResult.Success(rec(id)))
        vm.onSessionChanged(null)
        advanceUntilIdle()
        vm.onSessionChanged(null)
        advanceUntilIdle()
        assertEquals(2, repo.getCalls.size)
    }
}
