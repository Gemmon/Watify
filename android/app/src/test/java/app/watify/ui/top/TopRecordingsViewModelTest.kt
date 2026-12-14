package app.watify.ui.top

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeRatingsRepository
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

/** TR1–TR9 w docs/mobile-spec.md (zasady stronicowania jak LS). */
@OptIn(ExperimentalCoroutinesApi::class)
class TopRecordingsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repo = FakeRatingsRepository()

    private fun page(items: List<Recording>, total: Int, offset: Int) =
        ApiResult.Success(RecordingPage(items, total, offset))

    private fun TestScope.create(): TopRecordingsViewModel {
        val vm = TopRecordingsViewModel(repo, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Stan po TR2: 20 z 25. */
    private fun TestScope.afterFirstPage(): TopRecordingsViewModel {
        repo.topResponses.enqueue(page(recs(0, 20), total = 25, offset = 0))
        return create()
    }

    @Test
    fun `TR1 utworzenie VM laduje pierwsza strone rankingu`() = runTest {
        repo.topResponses.enqueueGate()
        val vm = TopRecordingsViewModel(repo, FakeErrorTranslator())
        assertTrue(vm.uiState.value.isLoading)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(20 to 0), repo.topCalls)
    }

    @Test
    fun `TR2 pierwsza strona 20 z 25`() = runTest {
        val vm = afterFirstPage()
        val s = vm.uiState.value
        assertEquals(recs(0, 20), s.items)
        assertFalse(s.isLoading)
        assertFalse(s.endReached)
        assertNull(s.error)
    }

    @Test
    fun `TR2 kolejnosc serwera zachowana`() = runTest {
        val items = listOf(rec("z"), rec("a"), rec("m"))
        repo.topResponses.enqueue(page(items, total = 3, offset = 0))
        val vm = create()
        assertEquals(items, vm.uiState.value.items)
    }

    @Test
    fun `TR3 pusty ranking`() = runTest {
        repo.topResponses.enqueue(page(emptyList(), total = 0, offset = 0))
        val vm = create()
        val s = vm.uiState.value
        assertTrue(s.items.isEmpty())
        assertTrue(s.endReached)
        assertNull(s.error)
        assertFalse(s.isLoading)
    }

    @Test
    fun `TR4 blad i retry`() = runTest {
        val f = ApiFailure.Network
        repo.topResponses.enqueue(ApiResult.Failure(f))
        val vm = create()
        assertEquals(t(f), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isLoading)

        val gate = repo.topResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(20 to 0, 20 to 0), repo.topCalls)

        gate.complete(page(recs(0, 20), total = 25, offset = 0))
        advanceUntilIdle()
        assertEquals(recs(0, 20), vm.uiState.value.items)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `TR5 loadMore dokleja ostatnia strone i konczy liste`() = runTest {
        val vm = afterFirstPage()
        val gate = repo.topResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoadingMore)
        assertEquals(20 to 20, repo.topCalls.last())

        gate.complete(page(recs(20, 5), total = 25, offset = 20))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(recs(0, 25), s.items)
        assertTrue(s.endReached)
        assertFalse(s.isLoadingMore)

        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0, 20 to 20), repo.topCalls)
    }

    @Test
    fun `TR6 loadMore w trakcie pierwszego ladowania ignorowane`() = runTest {
        repo.topResponses.enqueueGate()
        val vm = create()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0), repo.topCalls)
    }

    @Test
    fun `TR6 loadMore w trakcie odswiezania ignorowane`() = runTest {
        val vm = afterFirstPage()
        repo.topResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0, 20 to 0), repo.topCalls)
    }

    @Test
    fun `TR6 loadMore w trakcie ladowania kolejnej strony ignorowane`() = runTest {
        val vm = afterFirstPage()
        repo.topResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0, 20 to 20), repo.topCalls)
    }

    @Test
    fun `TR7 blad loadMore`() = runTest {
        val vm = afterFirstPage()
        val f = ApiFailure.Http(500, null)
        repo.topResponses.enqueue(ApiResult.Failure(f))
        vm.loadMore()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.loadMoreError)
        assertEquals(recs(0, 20), s.items)
        assertFalse(s.isLoadingMore)

        // Jak LS9: ponowne loadMore czyści błąd i woła ten sam offset.
        repo.topResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertNull(vm.uiState.value.loadMoreError)
        assertEquals(listOf(20 to 0, 20 to 20, 20 to 20), repo.topCalls)
    }

    @Test
    fun `TR8 refresh zastepuje liste`() = runTest {
        val vm = afterFirstPage()
        val gate = repo.topResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isRefreshing)
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(20 to 0, repo.topCalls.last())

        val fresh = listOf(rec("n1"), rec("n2"))
        gate.complete(page(fresh, total = 2, offset = 0))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(fresh, s.items)
        assertTrue(s.endReached)
        assertFalse(s.isRefreshing)
        assertNull(s.error)
    }

    @Test
    fun `TR9 duplikat na drugiej stronie pominiety`() = runTest {
        repo.topResponses.enqueue(page(recs(0, 20), total = 45, offset = 0))
        val vm = create()
        val second = listOf(rec("r19")) + recs(20, 19)
        repo.topResponses.enqueue(page(second, total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        val items = vm.uiState.value.items
        assertEquals(recs(0, 39), items)

        repo.topResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        // Jak LS12: offset wg liczby zwróconej przez serwer.
        assertEquals(20 to 40, repo.topCalls.last())
    }
}
