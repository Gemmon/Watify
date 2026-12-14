package app.watify.ui.profile

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.playlists.PlaylistPage
import app.watify.data.playlists.PlaylistSummary
import app.watify.ui.testing.BOB
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakePlaylistsRepository.ListCall
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.summaries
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

/** PP1–PP6 w docs/mobile-spec.md (`userId = "u1"`). */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePlaylistsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val uid = "u1"
    private val repo = FakePlaylistsRepository()
    private val account = FakeAccountRepository(SessionState.Guest)

    private val call = ListCall(uid, 100, 0, null)

    private fun page(items: List<PlaylistSummary>, total: Int = items.size) =
        ApiResult.Success(PlaylistPage(items, total, 0))

    /** [acc] — osobne konto dla pętli po sesjach (wcześniejsze VM nie widzą kolejnych zmian). */
    private fun TestScope.create(
        session: SessionState = SessionState.Guest,
        acc: FakeAccountRepository = account,
    ): ProfilePlaylistsViewModel {
        acc.session.value = session
        val vm = ProfilePlaylistsViewModel(uid, repo, acc, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.loaded(
        session: SessionState = SessionState.Guest,
        acc: FakeAccountRepository = account,
    ): ProfilePlaylistsViewModel {
        repo.listResponses.enqueue(page(summaries(0, 3), total = 3))
        return create(session, acc)
    }

    @Test
    fun `PP1 utworzenie VM pobiera playlisty niezaleznie od sesji`() = runTest {
        for (session in listOf(SessionState.Guest, SessionState.Loading, SessionState.LoggedIn(JAN))) {
            repo.listCalls.clear()
            repo.listResponses.enqueueGate()
            val vm = create(session, FakeAccountRepository(session))
            assertTrue("$session", vm.uiState.value.isLoading)
            assertEquals("$session", listOf(call), repo.listCalls)
        }
    }

    @Test
    fun `PP2 sukces`() = runTest {
        repo.listResponses.enqueue(page(summaries(0, 3), total = 150))
        val s = create().uiState.value
        assertEquals(summaries(0, 3), s.items)
        assertEquals(150, s.total)
        assertFalse(s.isLoading)
        assertNull(s.error)
        assertTrue(s.truncated)
    }

    @Test
    fun `PP2 truncated false gdy pobrano wszystkie`() = runTest {
        val s = loaded().uiState.value
        assertEquals(3, s.total)
        assertFalse(s.truncated)
    }

    @Test
    fun `PP3 porazka, potem retry`() = runTest {
        val f = ApiFailure.Network
        repo.listResponses.enqueue(ApiResult.Failure(f))
        val vm = create()
        var s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)

        val gate = repo.listResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        s = vm.uiState.value
        assertTrue(s.isLoading)
        assertEquals(listOf(call, call), repo.listCalls)

        gate.complete(page(summaries(0, 2)))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(summaries(0, 2), s.items)
        assertFalse(s.isLoading)
        assertNull(s.error)
    }

    @Test
    fun `PP3 retry bez bledu ignorowane`() = runTest {
        val vm = loaded()
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf(call), repo.listCalls)
    }

    @Test
    fun `PP4 isOwn wg sesji`() = runTest {
        val cases = listOf(
            SessionState.LoggedIn(JAN) to true,
            SessionState.LoggedIn(BOB) to false,
            SessionState.Guest to false,
            SessionState.Loading to false,
        )
        for ((session, expected) in cases) {
            val vm = loaded(session, FakeAccountRepository(session))
            assertEquals("$session", expected, vm.uiState.value.isOwn)
        }
    }

    @Test
    fun `PP4 isOwn sledzi zmiany sesji`() = runTest {
        val vm = loaded(SessionState.LoggedIn(JAN))
        assertTrue(vm.uiState.value.isOwn)
        repo.listResponses.enqueue(page(summaries(0, 3)))
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isOwn)
        repo.listResponses.enqueue(page(summaries(0, 3)))
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isOwn)
    }

    @Test
    fun `PP5 zmiana ogladajacego odswieza liste`() = runTest {
        val vm = loaded(SessionState.Guest)
        val gate = repo.listResponses.enqueueGate()
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(listOf(call, call), repo.listCalls)
        // LUKA: „jak refresh()” — przyjęto, że bez isLoading i z zachowaniem dotychczasowych items.
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(summaries(0, 3), vm.uiState.value.items)

        val withUnlisted = summaries(0, 5)
        gate.complete(page(withUnlisted))
        advanceUntilIdle()
        assertEquals(withUnlisted, vm.uiState.value.items)
    }

    @Test
    fun `PP5 Loading do Guest bez dodatkowego wywolania`() = runTest {
        val vm = loaded(SessionState.Loading)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(listOf(call), repo.listCalls)
        assertFalse(vm.uiState.value.isOwn)
    }

    @Test
    fun `PP5 Loading do LoggedIn bez dodatkowego wywolania`() = runTest {
        val vm = loaded(SessionState.Loading)
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(listOf(call), repo.listCalls)
        assertTrue(vm.uiState.value.isOwn)
    }

    @Test
    fun `PP5 zmiana ogladajacego w trakcie ladowania pominieta`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create(SessionState.Guest)
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(listOf(call), repo.listCalls)
        assertTrue(vm.uiState.value.isOwn)
    }

    @Test
    fun `PP6 refresh zastepuje liste`() = runTest {
        val vm = loaded()
        val gate = repo.listResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(call, call), repo.listCalls)
        assertFalse(vm.uiState.value.isLoading)

        val fresh = summaries(10, 2)
        gate.complete(page(fresh, total = 2))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(fresh, s.items)
        assertEquals(2, s.total)
        assertNull(s.error)
    }

    @Test
    fun `PP6 porazka refresh zostawia liste`() = runTest {
        val vm = loaded()
        val f = ApiFailure.Http(500, null)
        repo.listResponses.enqueue(ApiResult.Failure(f))
        vm.refresh()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(summaries(0, 3), s.items)
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)
    }

    @Test
    fun `PP6 refresh w trakcie ladowania ignorowane`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create()
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(call), repo.listCalls)
    }
}
