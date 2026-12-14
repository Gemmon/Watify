package app.watify.ui.safety

import app.watify.core.ApiFailure
import app.watify.data.safety.ReportReason
import app.watify.data.safety.ReportTarget
import app.watify.data.safety.reasonsFor
import app.watify.ui.common.REPORT_DETAILS_MAX
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeSafetyRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReportViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val safety = FakeSafetyRepository()

    private fun TestScope.vm(target: ReportTarget = ReportTarget.Track) =
        ReportViewModel(ReportSubject(target, "x1"), safety, FakeErrorTranslator()).also { collectAll(it.uiState) }

    @Test
    fun `copyright is a reason only for tracks and playlists`() {
        for (target in ReportTarget.entries) {
            val reasons = reasonsFor(target)
            val hasCopyright = target == ReportTarget.Track || target == ReportTarget.Playlist
            assertEquals(target.name, hasCopyright, ReportReason.Copyright in reasons)
            assertTrue(reasons.containsAll(listOf(ReportReason.Abuse, ReportReason.Spam, ReportReason.Other)))
        }
    }

    @Test
    fun `a report carries its reason and details`() = runTest {
        safety.reportResponses.succeed(Unit)
        val vm = vm(ReportTarget.Comment)
        vm.onReasonChange(ReportReason.Spam)
        vm.onDetailsChange("Adverts")
        vm.send()
        assertEquals(listOf("report(Comment,x1,Spam,Adverts)"), safety.calls)
        assertTrue(vm.uiState.value.isSent)
    }

    @Test
    fun `details may be left out`() = runTest {
        val vm = vm()
        vm.send()
        assertEquals(listOf("report(Track,x1,Abuse,null)"), safety.calls)
    }

    @Test
    fun `details of 2000 characters are sent and longer ones never`() = runTest {
        val limit = vm()
        limit.onDetailsChange("x".repeat(REPORT_DETAILS_MAX))
        limit.send()
        assertEquals("report(Track,x1,Abuse,${"x".repeat(2000)})", safety.calls.single())
        val over = vm()
        over.onDetailsChange("x".repeat(REPORT_DETAILS_MAX + 1))
        over.send()
        assertTrue(safety.calls.none { it.contains("x".repeat(2001)) })
    }

    @Test
    fun `a failed report can be sent again`() = runTest {
        safety.reportResponses.fail()
        safety.reportResponses.succeed(Unit)
        val vm = vm()
        vm.send()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSent)
        assertFalse(vm.uiState.value.isSending)
        vm.send()
        assertTrue(vm.uiState.value.isSent)
    }

    @Test
    fun `a second tap does not report twice`() = runTest {
        val vm = vm()
        vm.send()
        assertTrue(vm.uiState.value.isSending)
        vm.send()
        assertEquals(1, safety.calls.size)
    }
}
