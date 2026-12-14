package app.watify.ui.recordings

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeRecordingsRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.recs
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

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repo = FakeRecordingsRepository()

    private fun page(items: List<Recording>, total: Int, offset: Int) =
        ApiResult.Success(RecordingPage(items, total, offset))

    private fun TestScope.create(): RecordingsViewModel {
        val vm = RecordingsViewModel(repo, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Stan po LS2: 20 z 45 elementów. */
    private fun TestScope.afterFirstPage(): RecordingsViewModel {
        repo.listResponses.enqueue(page(recs(0, 20), total = 45, offset = 0))
        return create()
    }

    /** Stan po LS4: błąd pierwszego ładowania. */
    private val firstFailure = ApiFailure.Network

    private fun TestScope.afterFirstFailure(): RecordingsViewModel {
        repo.listResponses.enqueue(ApiResult.Failure(firstFailure))
        return create()
    }

    @Test
    fun `LS1 utworzenie VM od razu laduje pierwsza strone`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = RecordingsViewModel(repo, FakeErrorTranslator())
        assertTrue(vm.uiState.value.isLoading)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(20 to 0), repo.listCalls)
    }

    @Test
    fun `LS2 pierwsza strona 20 z 45`() = runTest {
        val vm = afterFirstPage()
        val s = vm.uiState.value
        assertEquals(recs(0, 20), s.items)
        assertFalse(s.isLoading)
        assertFalse(s.endReached)
        assertNull(s.error)
    }

    @Test
    fun `LS3 pusta lista`() = runTest {
        repo.listResponses.enqueue(page(emptyList(), total = 0, offset = 0))
        val vm = create()
        val s = vm.uiState.value
        assertTrue(s.items.isEmpty())
        assertTrue(s.endReached)
        assertNull(s.error)
        assertFalse(s.isLoading)
    }

    @Test
    fun `LS4 blad pierwszego ladowania`() = runTest {
        val vm = afterFirstFailure()
        val s = vm.uiState.value
        assertEquals(t(firstFailure), s.error)
        assertTrue(s.items.isEmpty())
        assertFalse(s.isLoading)
    }

    @Test
    fun `LS5 retry po bledzie laduje ponownie`() = runTest {
        val vm = afterFirstFailure()
        val gate = repo.listResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(20 to 0, 20 to 0), repo.listCalls)

        gate.complete(page(recs(0, 20), total = 45, offset = 0))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(recs(0, 20), s.items)
        assertFalse(s.isLoading)
        assertFalse(s.endReached)
        assertNull(s.error)
    }

    @Test
    fun `LS6 loadMore dokleja kolejna strone`() = runTest {
        val vm = afterFirstPage()
        val gate = repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoadingMore)
        assertEquals(20 to 20, repo.listCalls.last())

        gate.complete(page(recs(20, 20), total = 45, offset = 20))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(recs(0, 40), s.items)
        assertFalse(s.isLoadingMore)
        assertFalse(s.endReached)
    }

    @Test
    fun `LS7 ostatnia strona konczy liste i kolejne loadMore nie woła repozytorium`() = runTest {
        val vm = afterFirstPage()
        repo.listResponses.enqueue(page(recs(20, 20), total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        repo.listResponses.enqueue(page(recs(40, 5), total = 45, offset = 40))
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0, 20 to 20, 20 to 40), repo.listCalls)
        assertEquals(recs(0, 45), vm.uiState.value.items)
        assertTrue(vm.uiState.value.endReached)

        vm.loadMore()
        advanceUntilIdle()
        assertEquals(3, repo.listCalls.size)
    }

    @Test
    fun `LS8 loadMore w trakcie pierwszego ladowania jest ignorowane`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0), repo.listCalls)
    }

    @Test
    fun `LS8 loadMore w trakcie odswiezania jest ignorowane`() = runTest {
        val vm = afterFirstPage()
        repo.listResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0, 20 to 0), repo.listCalls)
    }

    @Test
    fun `LS8 loadMore w trakcie ladowania kolejnej strony jest ignorowane`() = runTest {
        val vm = afterFirstPage()
        repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0, 20 to 20), repo.listCalls)
    }

    @Test
    fun `LS9 blad loadMore i ponowienie tego samego offsetu`() = runTest {
        val vm = afterFirstPage()
        val f = ApiFailure.Http(500, null)
        repo.listResponses.enqueue(ApiResult.Failure(f))
        vm.loadMore()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(t(f), s.loadMoreError)
        assertEquals(recs(0, 20), s.items)
        assertFalse(s.isLoadingMore)

        repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.loadMoreError)
        assertEquals(listOf(20 to 0, 20 to 20, 20 to 20), repo.listCalls)
    }

    @Test
    fun `LS10 refresh zastepuje liste`() = runTest {
        val vm = afterFirstPage()
        repo.listResponses.enqueue(page(recs(20, 20), total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(40, vm.uiState.value.items.size)
        // Dodatkowo błąd kolejnej strony, żeby sprawdzić czyszczenie loadMoreError.
        repo.listResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.loadMore()
        advanceUntilIdle()

        val gate = repo.listResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isRefreshing)
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(20 to 0, repo.listCalls.last())

        val fresh = listOf(rec("n1"), rec("n2"))
        gate.complete(page(fresh, total = 2, offset = 0))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(fresh, s.items)
        assertTrue(s.endReached)
        assertNull(s.error)
        assertNull(s.loadMoreError)
        assertFalse(s.isRefreshing)
    }

    @Test
    fun `LS10 refresh przelicza endReached na false gdy sa kolejne strony`() = runTest {
        repo.listResponses.enqueue(page(recs(0, 3), total = 3, offset = 0))
        val vm = create()
        assertTrue(vm.uiState.value.endReached)
        repo.listResponses.enqueue(page(recs(10, 20), total = 45, offset = 0))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(recs(10, 20), vm.uiState.value.items)
        assertFalse(vm.uiState.value.endReached)
    }

    @Test
    fun `LS11 blad refresh przy niepustej liscie`() = runTest {
        val vm = afterFirstPage()
        val f = ApiFailure.Http(503, null)
        repo.listResponses.enqueue(ApiResult.Failure(f))
        vm.refresh()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(recs(0, 20), s.items)
        assertEquals(t(f), s.error)
        assertFalse(s.isRefreshing)
    }

    @Test
    fun `LS12 duplikat na drugiej stronie jest pomijany`() = runTest {
        val vm = afterFirstPage()
        // Serwer zwraca 20 elementów, z czego pierwszy (r19) jest już na liście.
        val second = listOf(rec("r19")) + recs(20, 19)
        repo.listResponses.enqueue(page(second, total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        val items = vm.uiState.value.items
        assertEquals(recs(0, 39), items)
        assertEquals(items.size, items.map { it.id }.toSet().size)

        repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        // następny offset = 20 + 20 (liczba zwrócona przez serwer), nie 39
        assertEquals(20 to 40, repo.listCalls.last())
    }

    @Test
    fun `LS13 loadMore przy pustej liscie po bledzie jest ignorowane`() = runTest {
        val vm = afterFirstFailure()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0), repo.listCalls)
    }
}
