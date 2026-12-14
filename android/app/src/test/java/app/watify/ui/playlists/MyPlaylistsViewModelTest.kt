package app.watify.ui.playlists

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
import app.watify.ui.testing.summary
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

/** MP1–MP13 w docs/mobile-spec.md (stronicowanie jak LS z `listForUser(me, 20, offset)`). */
@OptIn(ExperimentalCoroutinesApi::class)
class MyPlaylistsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repo = FakePlaylistsRepository()
    private val account = FakeAccountRepository(SessionState.Loading)

    private fun page(items: List<PlaylistSummary>, total: Int, offset: Int = 0) =
        ApiResult.Success(PlaylistPage(items, total, offset))

    private fun call(offset: Int, user: String = "u1") = ListCall(user, 20, offset, null)

    private fun TestScope.create(session: SessionState): MyPlaylistsViewModel {
        account.session.value = session
        val vm = MyPlaylistsViewModel(repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Stan po MP2: JAN, 20 z 45. */
    private fun TestScope.loaded(): MyPlaylistsViewModel {
        repo.listResponses.enqueue(page(summaries(0, 20), total = 45))
        return create(SessionState.LoggedIn(JAN))
    }

    private fun TestScope.loadMore(vm: MyPlaylistsViewModel) {
        vm.loadMore()
        advanceUntilIdle()
    }

    // --- MP1–MP5 ---

    @Test
    fun `MP1 sesja Loading - ladowanie bez wywolan`() = runTest {
        val vm = create(SessionState.Loading)
        val s = vm.uiState.value
        assertTrue(s.isLoading)
        assertFalse(s.isGuest)
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `MP2 zalogowany od razu - pierwsza strona`() = runTest {
        val vm = loaded()
        assertEquals(listOf(call(0)), repo.listCalls)
        val s = vm.uiState.value
        assertEquals(summaries(0, 20), s.items)
        assertEquals(45, s.total)
        assertFalse(s.isLoading)
        assertFalse(s.endReached)
        assertNull(s.error)
        assertFalse(s.isGuest)
    }

    @Test
    fun `MP2 zalogowanie po Loading - jedno wywolanie`() = runTest {
        val vm = create(SessionState.Loading)
        repo.listResponses.enqueue(page(summaries(0, 20), total = 45))
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(listOf(call(0)), repo.listCalls)
        val s = vm.uiState.value
        assertEquals(summaries(0, 20), s.items)
        assertEquals(45, s.total)
        assertFalse(s.isLoading)
        assertFalse(s.endReached)
    }

    @Test
    fun `MP3 gosc - zacheta bez wywolan`() = runTest {
        val vm = create(SessionState.Guest)
        val s = vm.uiState.value
        assertTrue(s.isGuest)
        assertFalse(s.isLoading)
        assertTrue(s.items.isEmpty())
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `MP4 pusta odpowiedz`() = runTest {
        repo.listResponses.enqueue(page(emptyList(), total = 0))
        val s = create(SessionState.LoggedIn(JAN)).uiState.value
        assertTrue(s.items.isEmpty())
        assertTrue(s.endReached)
        assertNull(s.error)
        assertFalse(s.isLoading)
    }

    @Test
    fun `MP5 porazka, potem retry`() = runTest {
        val f = ApiFailure.Network
        repo.listResponses.enqueue(ApiResult.Failure(f))
        val vm = create(SessionState.LoggedIn(JAN))
        var s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)
        assertTrue(s.items.isEmpty())

        val gate = repo.listResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.error)
        assertTrue(s.isLoading)
        assertEquals(listOf(call(0), call(0)), repo.listCalls)

        gate.complete(page(summaries(0, 20), total = 45))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(summaries(0, 20), s.items)
        assertFalse(s.isLoading)
    }

    // --- MP6: doładowanie (jak LS6–LS9, LS12, LS13) ---

    @Test
    fun `MP6 loadMore dokleja druga strone`() = runTest {
        val vm = loaded()
        val gate = repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoadingMore)
        assertEquals(listOf(call(0), call(20)), repo.listCalls)

        gate.complete(page(summaries(20, 20), total = 45, offset = 20))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(summaries(0, 40), s.items)
        assertFalse(s.isLoadingMore)
        assertFalse(s.endReached)
    }

    @Test
    fun `MP6 trzecia strona konczy liste (LS7)`() = runTest {
        val vm = loaded()
        repo.listResponses.enqueue(page(summaries(20, 20), total = 45, offset = 20))
        loadMore(vm)
        repo.listResponses.enqueue(page(summaries(40, 5), total = 45, offset = 40))
        loadMore(vm)
        val s = vm.uiState.value
        assertEquals(summaries(0, 45), s.items)
        assertTrue(s.endReached)
        assertEquals(45, s.total)

        loadMore(vm)
        assertEquals(listOf(call(0), call(20), call(40)), repo.listCalls)
    }

    @Test
    fun `MP6 loadMore w trakcie doladowania ignorowane (LS8)`() = runTest {
        val vm = loaded()
        repo.listResponses.enqueueGate()
        loadMore(vm)
        loadMore(vm)
        assertEquals(listOf(call(0), call(20)), repo.listCalls)
    }

    @Test
    fun `MP6 loadMore w trakcie pierwszego ladowania ignorowane (LS8)`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create(SessionState.LoggedIn(JAN))
        loadMore(vm)
        assertEquals(listOf(call(0)), repo.listCalls)
    }

    @Test
    fun `MP6 loadMore w trakcie odswiezania ignorowane (LS8)`() = runTest {
        val vm = loaded()
        repo.listResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        loadMore(vm)
        assertEquals(listOf(call(0), call(0)), repo.listCalls)
    }

    @Test
    fun `MP6 blad doladowania i ponowienie (LS9)`() = runTest {
        val vm = loaded()
        val f = ApiFailure.Network
        repo.listResponses.enqueue(ApiResult.Failure(f))
        loadMore(vm)
        var s = vm.uiState.value
        assertEquals(t(f), s.loadMoreError)
        assertEquals(summaries(0, 20), s.items)
        assertFalse(s.isLoadingMore)

        repo.listResponses.enqueueGate()
        loadMore(vm)
        s = vm.uiState.value
        assertNull(s.loadMoreError)
        assertEquals(listOf(call(0), call(20), call(20)), repo.listCalls)
    }

    @Test
    fun `MP6 duplikat id pominiety, offset wg liczby zwroconych (LS12)`() = runTest {
        val vm = loaded()
        // Druga strona: 20 elementów, pierwszy to duplikat p19.
        val second = listOf(summary("p19")) + summaries(20, 19)
        repo.listResponses.enqueue(page(second, total = 45, offset = 20))
        loadMore(vm)
        val s = vm.uiState.value
        assertEquals(summaries(0, 39), s.items)

        repo.listResponses.enqueueGate()
        loadMore(vm)
        assertEquals(call(40), repo.listCalls.last())
    }

    @Test
    fun `MP6 loadMore po bledzie pierwszego ladowania ignorowane (LS13)`() = runTest {
        repo.listResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create(SessionState.LoggedIn(JAN))
        loadMore(vm)
        assertEquals(listOf(call(0)), repo.listCalls)
    }

    // --- MP7 ---

    @Test
    fun `MP7 refresh zastepuje liste`() = runTest {
        val vm = loaded()
        val gate = repo.listResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.isRefreshing)
        assertFalse(s.isLoading)
        assertEquals(listOf(call(0), call(0)), repo.listCalls)

        val fresh = summaries(100, 3)
        gate.complete(page(fresh, total = 3))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(fresh, s.items)
        assertEquals(3, s.total)
        assertFalse(s.isRefreshing)
    }

    @Test
    fun `MP7 porazka refresh zostawia liste`() = runTest {
        val vm = loaded()
        val f = ApiFailure.Http(500, null)
        repo.listResponses.enqueue(ApiResult.Failure(f))
        vm.refresh()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(summaries(0, 20), s.items)
        assertEquals(t(f), s.error)
        assertFalse(s.isRefreshing)
    }

    // --- MP8–MP10: zmiany sesji ---

    @Test
    fun `MP8 wylogowanie czysci liste`() = runTest {
        val vm = loaded()
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.isGuest)
        assertTrue(s.items.isEmpty())
        assertFalse(s.isLoading)
        assertEquals(listOf(call(0)), repo.listCalls)
    }

    @Test
    fun `MP8 spozniona odpowiedz po wylogowaniu nic nie zmienia`() = runTest {
        val gate = repo.listResponses.enqueueGate()
        val vm = create(SessionState.LoggedIn(JAN))
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        gate.complete(page(summaries(0, 20), total = 45))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.isGuest)
        assertTrue(s.items.isEmpty())
        assertFalse(s.isLoading)
        assertEquals(listOf(call(0)), repo.listCalls)
    }

    @Test
    fun `MP9 zalogowanie po goscu laduje liste`() = runTest {
        val vm = create(SessionState.Guest)
        repo.listResponses.enqueueGate()
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.isGuest)
        assertTrue(s.isLoading)
        assertEquals(listOf(call(0)), repo.listCalls)
    }

    @Test
    fun `MP10 zmiana uzytkownika - stan od nowa`() = runTest {
        val vm = loaded()
        val gate = repo.listResponses.enqueueGate()
        account.session.value = SessionState.LoggedIn(BOB)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.items.isEmpty())
        assertTrue(s.isLoading)
        assertEquals(listOf(call(0), call(0, "u2")), repo.listCalls)

        val bobs = summaries(50, 2, ownerId = "u2")
        gate.complete(page(bobs, total = 2))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(bobs, s.items)
        assertEquals(2, s.total)
    }

    @Test
    fun `MP10 spozniona odpowiedz dla u1 nic nie zmienia`() = runTest {
        val janGate = repo.listResponses.enqueueGate()
        val vm = create(SessionState.LoggedIn(JAN))
        val bobGate = repo.listResponses.enqueueGate()
        account.session.value = SessionState.LoggedIn(BOB)
        advanceUntilIdle()
        assertEquals(listOf(call(0), call(0, "u2")), repo.listCalls)

        janGate.complete(page(summaries(0, 20), total = 45))
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.items.isEmpty())
        assertTrue(s.isLoading)

        val bobs = summaries(50, 2, ownerId = "u2")
        bobGate.complete(page(bobs, total = 2))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(bobs, s.items)
        assertFalse(s.isLoading)
    }

    // --- MP11–MP13 ---

    @Test
    fun `MP11 akcje przy goscu i Loading ignorowane`() = runTest {
        for (session in listOf(SessionState.Guest, SessionState.Loading)) {
            val vm = create(session)
            vm.refresh()
            vm.loadMore()
            vm.retry()
            advanceUntilIdle()
            assertTrue("$session", repo.calls.isEmpty())
            assertEquals("$session", session == SessionState.Guest, vm.uiState.value.isGuest)
        }
    }

    // LUKA: nie określono, czy „pierwsze onResume” liczy się także wtedy, gdy zostało zignorowane
    // (gość / Loading / ładowanie) — testy wołają pierwsze onResume dopiero po MP2 albo w stanie,
    // w którym i tak ma być ignorowane.
    @Test
    fun `MP12 pierwsze onResume nic nie robi, kolejne odswieza`() = runTest {
        val vm = loaded()
        vm.onResume()
        advanceUntilIdle()
        assertEquals(listOf(call(0)), repo.listCalls)
        assertFalse(vm.uiState.value.isRefreshing)

        val gate = repo.listResponses.enqueueGate()
        vm.onResume()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.isRefreshing)
        assertFalse(s.isLoading)
        assertEquals(listOf(call(0), call(0)), repo.listCalls)

        val fresh = summaries(100, 2)
        gate.complete(page(fresh, total = 2))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(fresh, s.items)
        assertFalse(s.isRefreshing)
    }

    @Test
    fun `MP12 onResume przy goscu i Loading ignorowane`() = runTest {
        for (session in listOf(SessionState.Guest, SessionState.Loading)) {
            val vm = create(session)
            vm.onResume()
            vm.onResume()
            advanceUntilIdle()
            assertTrue("$session", repo.calls.isEmpty())
        }
    }

    @Test
    fun `MP12 onResume w trakcie pierwszego ladowania ignorowane`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create(SessionState.LoggedIn(JAN))
        vm.onResume()
        vm.onResume()
        advanceUntilIdle()
        assertEquals(listOf(call(0)), repo.listCalls)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun `MP12 onResume w trakcie odswiezania i doladowania ignorowane`() = runTest {
        val vm = loaded()
        vm.onResume() // pierwsze — nic
        advanceUntilIdle()
        val refreshGate = repo.listResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        vm.onResume()
        advanceUntilIdle()
        assertEquals(listOf(call(0), call(0)), repo.listCalls)

        refreshGate.complete(page(summaries(0, 20), total = 45))
        advanceUntilIdle()
        repo.listResponses.enqueueGate()
        loadMore(vm)
        vm.onResume()
        advanceUntilIdle()
        assertEquals(listOf(call(0), call(0), call(20)), repo.listCalls)
    }

    @Test
    fun `MP13 refresh w trakcie pierwszego ladowania ignorowane`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create(SessionState.LoggedIn(JAN))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(call(0)), repo.listCalls)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun `MP13 refresh w trakcie odswiezania ignorowane`() = runTest {
        val vm = loaded()
        repo.listResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(call(0), call(0)), repo.listCalls)
    }
}
