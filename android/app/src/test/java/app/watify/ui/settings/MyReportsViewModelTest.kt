package app.watify.ui.settings

import app.watify.data.Page
import app.watify.data.safety.ReportStatus
import app.watify.data.safety.ReportTarget
import app.watify.data.safety.SubmittedReport
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeSafetyRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.succeed
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** C7: the reports I filed, with L1 to L3. */
class MyReportsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val safety = FakeSafetyRepository()

    private fun TestScope.vm() = MyReportsViewModel(FakeErrorTranslator()) { cursor -> safety.myReports(20, cursor) }
        .also { collectAll(it.uiState) }

    private fun report(id: String, status: ReportStatus = ReportStatus.Open, label: String? = "Label $id") =
        SubmittedReport(id, ReportTarget.Track, label, status, 1_000L)

    private fun reports(vararg ids: String, next: String? = null) = Page(ids.map { report(it) }, next)
    private val MyReportsViewModel.ids get() = uiState.value.items.map { it.id }

    @Test
    fun `reports come page by page without repeats`() = runTest {
        safety.myReportsResponses.succeed(reports("r1", next = "c1"))
        safety.myReportsResponses.succeed(reports("r1", "r2"))
        val vm = vm()
        vm.loadMore()
        assertEquals(listOf("myReports(null)", "myReports(c1)"), safety.calls)
        assertEquals(listOf("r1", "r2"), vm.ids)
        assertTrue(vm.uiState.value.endReached)
    }

    @Test
    fun `a report whose target is gone keeps its absent label and its status`() = runTest {
        safety.myReportsResponses.succeed(
            Page(listOf(report("r1", ReportStatus.NoAction, label = null), report("r2", ReportStatus.ActionTaken))),
        )
        val vm = vm()
        val items = vm.uiState.value.items
        assertEquals(null, items[0].targetLabel)
        assertEquals(listOf(ReportStatus.NoAction, ReportStatus.ActionTaken), items.map { it.status })
    }

    @Test
    fun `no reports ends the list empty`() = runTest {
        safety.myReportsResponses.succeed(Page(emptyList()))
        val vm = vm()
        assertTrue(vm.uiState.value.items.isEmpty())
        assertTrue(vm.uiState.value.endReached)
    }

    @Test
    fun `a failed refresh keeps the old list`() = runTest {
        safety.myReportsResponses.succeed(reports("r1", "r2"))
        safety.myReportsResponses.fail()
        val vm = vm()
        vm.refresh()
        assertEquals(listOf("r1", "r2"), vm.ids)
        assertNotNull(vm.uiState.value.error)
    }

    @Test
    fun `a refresh that succeeds replaces the list`() = runTest {
        safety.myReportsResponses.succeed(reports("r1"))
        safety.myReportsResponses.succeed(reports("r3"))
        val vm = vm()
        vm.refresh()
        assertEquals(listOf("r3"), vm.ids)
    }

    @Test
    fun `a first page that fails shows the error and can be retried`() = runTest {
        safety.myReportsResponses.fail()
        safety.myReportsResponses.succeed(reports("r1"))
        val vm = vm()
        assertTrue(vm.uiState.value.items.isEmpty())
        assertNotNull(vm.uiState.value.error)
        vm.retry()
        assertEquals(listOf("r1"), vm.ids)
        assertEquals(null, vm.uiState.value.error)
    }
}
