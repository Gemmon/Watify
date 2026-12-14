package app.watify.ui.social

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.recordings.Recording
import app.watify.data.social.LikeState
import app.watify.ui.common.SocialEffect
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeLikesRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.socialRec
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

/** LK1–LK12 w docs/mobile-spec.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class LikeViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val id = "rec-1"
    private val repo = FakeLikesRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private fun l(liked: Boolean?, count: Int): Recording = socialRec(id, likedByMe = liked, likeCount = count)

    private fun TestScope.create(
        session: SessionState = SessionState.LoggedIn(JAN),
        recording: Recording? = null,
    ): LikeViewModel {
        account.session.value = session
        val vm = LikeViewModel(id, repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        if (recording != null) {
            vm.onRecording(recording)
            advanceUntilIdle()
        }
        return vm
    }

    private fun assertLike(vm: LikeViewModel, liked: Boolean, count: Int) {
        assertEquals("liked", liked, vm.uiState.value.liked)
        assertEquals("count", count, vm.uiState.value.count)
    }

    @Test
    fun `LK1 zalogowany polubione`() = runTest {
        val vm = create(recording = l(true, 3))
        assertLike(vm, liked = true, count = 3)
    }

    @Test
    fun `LK2 gosc nie widzi polubienia`() = runTest {
        val vm = create(SessionState.Guest, l(null, 3))
        assertLike(vm, liked = false, count = 3)
    }

    @Test
    fun `LK2 wylogowanie po LK1 zdejmuje polubienie`() = runTest {
        val vm = create(recording = l(true, 3))
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertLike(vm, liked = false, count = 3)
    }

    @Test
    fun `LK3 zalogowany z danymi goscia liked false`() = runTest {
        val vm = create(recording = l(null, 3))
        assertLike(vm, liked = false, count = 3)
    }

    @Test
    fun `LK4 gosc toggle daje RequireLogin bez wywolan`() = runTest {
        val vm = create(SessionState.Guest, l(null, 3))
        val effects = collectAll(vm.effects)
        val before = vm.uiState.value
        vm.toggle()
        advanceUntilIdle()
        assertEquals(listOf(SocialEffect.RequireLogin), effects)
        assertTrue(repo.calls.isEmpty())
        assertEquals(before, vm.uiState.value)
    }

    @Test
    fun `LK5 Loading toggle bez efektu i wywolan`() = runTest {
        val vm = create(SessionState.Loading, l(null, 3))
        val effects = collectAll(vm.effects)
        val before = vm.uiState.value
        vm.toggle()
        advanceUntilIdle()
        assertTrue(effects.isEmpty())
        assertTrue(repo.calls.isEmpty())
        assertEquals(before, vm.uiState.value)
    }

    @Test
    fun `LK6 toggle polubia optymistycznie`() = runTest {
        val vm = create(recording = l(false, 3))
        val gate = repo.likeResponses.enqueueGate()
        vm.toggle()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.liked)
        assertEquals(4, s.count)
        assertTrue(s.isPending)
        assertNull(s.error)
        assertEquals(listOf("like($id)"), repo.calls)

        gate.complete(ApiResult.Success(LikeState(likedByMe = true, likeCount = 7)))
        advanceUntilIdle()
        s = vm.uiState.value
        assertTrue(s.liked)
        assertEquals(7, s.count)
        assertFalse(s.isPending)
    }

    @Test
    fun `LK6 zmiana stanu od razu po toggle bez czekania na dispatcher`() = runTest {
        val vm = create(recording = l(false, 3))
        repo.likeResponses.enqueueGate()
        vm.toggle()
        assertTrue(vm.uiState.value.liked)
        assertEquals(4, vm.uiState.value.count)
    }

    @Test
    fun `LK7 toggle cofa polubienie optymistycznie`() = runTest {
        val vm = create(recording = l(true, 3))
        val gate = repo.unlikeResponses.enqueueGate()
        vm.toggle()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.liked)
        assertEquals(2, s.count)
        assertTrue(s.isPending)
        assertEquals(listOf("unlike($id)"), repo.calls)

        gate.complete(ApiResult.Success(LikeState(likedByMe = false, likeCount = 1)))
        advanceUntilIdle()
        assertLike(vm, liked = false, count = 1)
        assertFalse(vm.uiState.value.isPending)
    }

    @Test
    fun `LK8 licznik nigdy ujemny`() = runTest {
        val vm = create(recording = l(true, 0))
        repo.unlikeResponses.enqueueGate()
        vm.toggle()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.liked)
        assertEquals(0, vm.uiState.value.count)
    }

    @Test
    fun `LK9 porazka like wycofuje stan`() = runTest {
        val vm = create(recording = l(false, 3))
        val f = ApiFailure.Network
        repo.likeResponses.enqueue(ApiResult.Failure(f))
        vm.toggle()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.liked)
        assertEquals(3, s.count)
        assertEquals(t(f), s.error)
        assertFalse(s.isPending)
    }

    @Test
    fun `LK9 porazka unlike wycofuje stan`() = runTest {
        val vm = create(recording = l(true, 3))
        val f = ApiFailure.Http(500, null)
        repo.unlikeResponses.enqueue(ApiResult.Failure(f))
        vm.toggle()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.liked)
        assertEquals(3, s.count)
        assertEquals(t(f), s.error)
        assertFalse(s.isPending)
    }

    @Test
    fun `LK10 toggle w trakcie ignorowane`() = runTest {
        val vm = create(recording = l(false, 3))
        repo.likeResponses.enqueueGate()
        vm.toggle()
        advanceUntilIdle()
        vm.toggle()
        advanceUntilIdle()
        assertEquals(listOf("like($id)"), repo.calls)
        assertTrue(vm.uiState.value.liked)
        assertEquals(4, vm.uiState.value.count)
    }

    @Test
    fun `LK11 nowe dane gdy nic nie trwa`() = runTest {
        val vm = create(recording = l(false, 3))
        repo.likeResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.toggle()
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)

        vm.onRecording(l(true, 10))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.liked)
        assertEquals(10, s.count)
        assertNull(s.error)
    }

    @Test
    fun `LK12 nowe dane w trakcie zadania a potem sukces`() = runTest {
        val vm = create(recording = l(false, 3))
        val gate = repo.likeResponses.enqueueGate()
        vm.toggle()
        advanceUntilIdle()

        vm.onRecording(l(true, 10))
        advanceUntilIdle()
        assertLike(vm, liked = true, count = 10)

        gate.complete(ApiResult.Success(LikeState(likedByMe = true, likeCount = 11)))
        advanceUntilIdle()
        assertLike(vm, liked = true, count = 11)
        assertFalse(vm.uiState.value.isPending)
    }

    @Test
    fun `LK12 nowe dane w trakcie zadania a potem porazka`() = runTest {
        val vm = create(recording = l(false, 3))
        val gate = repo.likeResponses.enqueueGate()
        vm.toggle()
        advanceUntilIdle()

        vm.onRecording(l(true, 10))
        advanceUntilIdle()
        assertLike(vm, liked = true, count = 10)

        val f = ApiFailure.Network
        gate.complete(ApiResult.Failure(f))
        advanceUntilIdle()
        // wycofanie do stanu sprzed kliknięcia
        assertLike(vm, liked = false, count = 3)
        assertEquals(t(f), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isPending)
    }

    // --- Rozstrzygnięcia arbitrażu ---

    @Test
    fun `LK12 isPending zostaje true do odpowiedzi`() = runTest {
        val vm = create(recording = l(false, 3))
        val gate = repo.likeResponses.enqueueGate()
        vm.toggle()
        advanceUntilIdle()

        vm.onRecording(l(true, 10))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isPending)

        // toggle nadal ignorowane (LK10)
        vm.toggle()
        advanceUntilIdle()
        assertEquals(listOf("like($id)"), repo.calls)

        gate.complete(ApiResult.Success(LikeState(likedByMe = true, likeCount = 11)))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isPending)
    }
}
