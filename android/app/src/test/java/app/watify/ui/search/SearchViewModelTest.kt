package app.watify.ui.search

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.ui.recordings.RecordingsUiState
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeRecordingsRepository
import app.watify.ui.testing.FakeRecordingsRepository.SearchCall
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.rec
import app.watify.ui.testing.recs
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

/** SQ1–SQ16 w docs/mobile-spec.md (stronicowanie wyników jak LS). */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repo = FakeRecordingsRepository()

    private val tooShort = "Wpisz co najmniej 2 znaki"
    private val tooLong = "Wpisz najwyżej 100 znaków"

    private fun page(items: List<Recording>, total: Int, offset: Int = 0) =
        ApiResult.Success(RecordingPage(items, total, offset))

    private fun bluesRecs(count: Int) = (0 until count).map { rec("b$it") }

    private fun TestScope.create(): SearchViewModel {
        val vm = SearchViewModel(repo, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.search(vm: SearchViewModel, text: String) {
        vm.onQueryChange(text)
        vm.submit()
        advanceUntilIdle()
    }

    /** Stan po SQ6: fraza "jazz", 20 z 45 wyników. */
    private fun TestScope.afterJazz(): SearchViewModel {
        val vm = create()
        repo.searchResponses.enqueue(page(recs(0, 20), total = 45))
        search(vm, "  jazz ")
        return vm
    }

    // --- Pole frazy ---

    @Test
    fun `SQ1 utworzenie VM bez wyszukiwania`() = runTest {
        val vm = create()
        val s = vm.uiState.value
        assertEquals("", s.query)
        assertNull(s.queryError)
        assertNull(s.submittedQuery)
        assertEquals(RecordingsUiState(), s.results)
        assertTrue(repo.searchCalls.isEmpty())
        assertTrue(repo.listCalls.isEmpty())
    }

    @Test
    fun `SQ2 onQueryChange tylko zmienia pole`() = runTest {
        val vm = create()
        vm.onQueryChange("ja")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("ja", s.query)
        assertNull(s.queryError)
        assertNull(s.submittedQuery)
        assertTrue(repo.searchCalls.isEmpty())
    }

    @Test
    fun `SQ3 za krotka fraza daje blad bez wywolania`() = runTest {
        val vm = create()
        search(vm, " a ")
        val s = vm.uiState.value
        assertEquals(tooShort, s.queryError)
        assertNull(s.submittedQuery)
        assertEquals(RecordingsUiState(), s.results)
        assertTrue(repo.searchCalls.isEmpty())
    }

    @Test
    fun `SQ3 za krotka fraza po SQ6 zostawia poprzednie wyniki`() = runTest {
        val vm = afterJazz()
        val before = vm.uiState.value
        search(vm, " a ")
        val s = vm.uiState.value
        assertEquals(tooShort, s.queryError)
        assertEquals("jazz", s.submittedQuery)
        assertEquals(before.results, s.results)
        assertEquals(1, repo.searchCalls.size)
    }

    @Test
    fun `SQ4 za dluga fraza daje blad bez wywolania`() = runTest {
        val vm = create()
        search(vm, "x".repeat(101))
        val s = vm.uiState.value
        assertEquals(tooLong, s.queryError)
        assertNull(s.submittedQuery)
        assertTrue(repo.searchCalls.isEmpty())
    }

    @Test
    fun `SQ5 onQueryChange czysci blad frazy`() = runTest {
        val vm = create()
        search(vm, " a ")
        assertEquals(tooShort, vm.uiState.value.queryError)
        vm.onQueryChange(" ab")
        advanceUntilIdle()
        assertNull(vm.uiState.value.queryError)
        assertEquals(" ab", vm.uiState.value.query)

        search(vm, "x".repeat(101))
        assertEquals(tooLong, vm.uiState.value.queryError)
        vm.onQueryChange("x")
        advanceUntilIdle()
        assertNull(vm.uiState.value.queryError)
        assertTrue(repo.searchCalls.isEmpty())
    }

    // --- Wyszukiwanie i stronicowanie ---

    @Test
    fun `SQ6 submit szuka przycietej frazy`() = runTest {
        val vm = create()
        vm.onQueryChange("  jazz ")
        val gate = repo.searchResponses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals("jazz", s.submittedQuery)
        assertNull(s.queryError)
        assertTrue(s.results.isLoading)
        assertEquals(listOf(SearchCall("jazz", 20, 0)), repo.searchCalls)

        gate.complete(page(recs(0, 20), total = 45))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(recs(0, 20), s.results.items)
        assertFalse(s.results.isLoading)
        assertFalse(s.results.endReached)
        assertNull(s.results.error)
        assertEquals(1, repo.searchCalls.size)
    }

    @Test
    fun `SQ7 brak wynikow`() = runTest {
        val vm = create()
        repo.searchResponses.enqueue(page(emptyList(), total = 0))
        search(vm, "jazz")
        val r = vm.uiState.value.results
        assertTrue(r.items.isEmpty())
        assertTrue(r.endReached)
        assertNull(r.error)
        assertFalse(r.isLoading)
    }

    @Test
    fun `SQ8 blad wyszukiwania`() = runTest {
        val vm = create()
        val f = ApiFailure.Http(422, """{"detail":[]}""")
        repo.searchResponses.enqueue(ApiResult.Failure(f))
        search(vm, "jazz")
        val s = vm.uiState.value
        assertEquals(t(f), s.results.error)
        assertFalse(s.results.isLoading)
        assertTrue(s.results.items.isEmpty())
        assertEquals("jazz", s.submittedQuery)
    }

    @Test
    fun `SQ9 retry po bledzie szuka tej samej frazy`() = runTest {
        val vm = create()
        repo.searchResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        search(vm, "jazz")
        // Pole zmienione, ale niezatwierdzone — retry dotyczy frazy wyników.
        vm.onQueryChange("blues")
        val gate = repo.searchResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf(SearchCall("jazz", 20, 0), SearchCall("jazz", 20, 0)), repo.searchCalls)
        assertTrue(vm.uiState.value.results.isLoading)
        assertNull(vm.uiState.value.results.error)

        gate.complete(page(recs(0, 20), total = 45))
        advanceUntilIdle()
        val r = vm.uiState.value.results
        assertEquals(recs(0, 20), r.items)
        assertFalse(r.isLoading)
        assertNull(r.error)
    }

    @Test
    fun `SQ10 loadMore dokleja kolejna strone`() = runTest {
        val vm = afterJazz()
        val gate = repo.searchResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.results.isLoadingMore)
        assertEquals(SearchCall("jazz", 20, 20), repo.searchCalls.last())

        gate.complete(page(recs(20, 20), total = 45, offset = 20))
        advanceUntilIdle()
        val r = vm.uiState.value.results
        assertEquals(recs(0, 40), r.items)
        assertFalse(r.isLoadingMore)
        assertFalse(r.endReached)
    }

    @Test
    fun `SQ10 trzecia strona konczy wyniki i pomija duplikaty`() = runTest {
        val vm = afterJazz()
        // Druga strona z duplikatem r19: offset kolejnej = 20 + 20 (liczba zwróconych).
        repo.searchResponses.enqueue(page(listOf(rec("r19")) + recs(20, 19), total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(recs(0, 39), vm.uiState.value.results.items)

        repo.searchResponses.enqueue(page(recs(40, 5), total = 45, offset = 40))
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(SearchCall("jazz", 20, 40), repo.searchCalls.last())
        assertTrue(vm.uiState.value.results.endReached)

        val calls = repo.searchCalls.size
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(calls, repo.searchCalls.size)
    }

    @Test
    fun `SQ11 refresh zastepuje wyniki`() = runTest {
        val vm = afterJazz()
        val gate = repo.searchResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        var r = vm.uiState.value.results
        assertTrue(r.isRefreshing)
        assertFalse(r.isLoading)
        assertEquals(SearchCall("jazz", 20, 0), repo.searchCalls.last())
        assertEquals(2, repo.searchCalls.size)

        gate.complete(page(listOf(rec("n1"), rec("n2")), total = 2))
        advanceUntilIdle()
        r = vm.uiState.value.results
        assertEquals(listOf(rec("n1"), rec("n2")), r.items)
        assertFalse(r.isRefreshing)
        assertTrue(r.endReached)
    }

    @Test
    fun `SQ12 pusta fraza czysci wyniki`() = runTest {
        for (empty in listOf("", "   ")) {
            val vm = afterJazz()
            val calls = repo.searchCalls.size
            search(vm, empty)
            val s = vm.uiState.value
            assertNull(s.submittedQuery)
            assertNull(s.queryError)
            assertEquals(RecordingsUiState(), s.results)
            assertEquals(calls, repo.searchCalls.size)
        }
    }

    // --- Wyścigi ---

    @Test
    fun `SQ13 odpowiedz dla starej frazy nie zmienia wynikow`() = runTest {
        val vm = create()
        val jazz = repo.searchResponses.enqueueGate()
        search(vm, "jazz")
        val blues = repo.searchResponses.enqueueGate()
        search(vm, "blues")
        assertEquals("blues", vm.uiState.value.submittedQuery)
        assertEquals(SearchCall("blues", 20, 0), repo.searchCalls.last())
        val snapshot = vm.uiState.value.results
        assertTrue(snapshot.isLoading)

        jazz.complete(page(recs(0, 20), total = 45))
        advanceUntilIdle()
        assertEquals(snapshot, vm.uiState.value.results)

        blues.complete(page(bluesRecs(3), total = 3))
        advanceUntilIdle()
        val r = vm.uiState.value.results
        assertEquals(bluesRecs(3), r.items)
        assertFalse(r.isLoading)
        assertTrue(r.endReached)
    }

    @Test
    fun `SQ13 blad dla starej frazy nie zmienia wynikow`() = runTest {
        val vm = create()
        val jazz = repo.searchResponses.enqueueGate()
        search(vm, "jazz")
        val blues = repo.searchResponses.enqueueGate()
        search(vm, "blues")
        val snapshot = vm.uiState.value.results

        jazz.complete(ApiResult.Failure(ApiFailure.Network))
        advanceUntilIdle()
        assertEquals(snapshot, vm.uiState.value.results)
        assertNull(vm.uiState.value.results.error)

        blues.complete(page(bluesRecs(2), total = 2))
        advanceUntilIdle()
        assertEquals(bluesRecs(2), vm.uiState.value.results.items)
        assertNull(vm.uiState.value.results.error)
    }

    @Test
    fun `SQ13 spozniona odpowiedz starej frazy po nowej nie nadpisuje wynikow`() = runTest {
        val vm = create()
        val jazz = repo.searchResponses.enqueueGate()
        search(vm, "jazz")
        repo.searchResponses.enqueue(page(bluesRecs(3), total = 3))
        search(vm, "blues")
        val snapshot = vm.uiState.value.results
        assertEquals(bluesRecs(3), snapshot.items)

        jazz.complete(page(recs(0, 20), total = 45))
        advanceUntilIdle()
        assertEquals(snapshot, vm.uiState.value.results)
        assertEquals("blues", vm.uiState.value.submittedQuery)
    }

    @Test
    fun `SQ14 nowa fraza w trakcie loadMore starej`() = runTest {
        val vm = afterJazz()
        val more = repo.searchResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(SearchCall("jazz", 20, 20), repo.searchCalls.last())

        val blues = repo.searchResponses.enqueueGate()
        search(vm, "blues")
        assertEquals(SearchCall("blues", 20, 0), repo.searchCalls.last())
        val snapshot = vm.uiState.value.results

        more.complete(page(recs(20, 20), total = 45, offset = 20))
        advanceUntilIdle()
        assertEquals(snapshot, vm.uiState.value.results)

        blues.complete(page(bluesRecs(20), total = 30))
        advanceUntilIdle()
        val r = vm.uiState.value.results
        assertEquals(bluesRecs(20), r.items)
        assertFalse(r.isLoadingMore)

        // Doładowanie nowej frazy nie jest blokowane przez porzucone doładowanie starej.
        repo.searchResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(SearchCall("blues", 20, 20), repo.searchCalls.last())
    }

    @Test
    fun `SQ14 blad loadMore starej frazy ignorowany`() = runTest {
        val vm = afterJazz()
        val more = repo.searchResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        repo.searchResponses.enqueue(page(bluesRecs(2), total = 2))
        search(vm, "blues")
        val snapshot = vm.uiState.value.results

        more.complete(ApiResult.Failure(ApiFailure.Network))
        advanceUntilIdle()
        assertEquals(snapshot, vm.uiState.value.results)
        assertNull(vm.uiState.value.results.loadMoreError)
    }

    @Test
    fun `SQ15 ponowne submit tej samej frazy szuka od nowa`() = runTest {
        val vm = afterJazz()
        repo.searchResponses.enqueueGate()
        search(vm, "jazz")
        assertEquals(listOf(SearchCall("jazz", 20, 0), SearchCall("jazz", 20, 0)), repo.searchCalls)
        assertTrue(vm.uiState.value.results.isLoading)
        assertEquals("jazz", vm.uiState.value.submittedQuery)
    }

    @Test
    fun `SQ16 akcje wynikow bez frazy ignorowane`() = runTest {
        val vm = create()
        vm.refresh()
        vm.loadMore()
        vm.retry()
        advanceUntilIdle()
        assertTrue(repo.searchCalls.isEmpty())
        assertEquals(RecordingsUiState(), vm.uiState.value.results)
    }

    @Test
    fun `SQ16 akcje wynikow po wyczyszczeniu frazy ignorowane`() = runTest {
        val vm = afterJazz()
        search(vm, "")
        val calls = repo.searchCalls.size
        vm.refresh()
        vm.loadMore()
        vm.retry()
        advanceUntilIdle()
        assertEquals(calls, repo.searchCalls.size)
        assertEquals(RecordingsUiState(), vm.uiState.value.results)
    }
}
