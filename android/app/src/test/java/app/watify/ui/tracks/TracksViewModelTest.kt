package app.watify.ui.tracks

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.Track
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.Responses
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TracksViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `it reads its pages and survives a failed refresh`() = runTest {
        val cursors = mutableListOf<String?>()
        val responses = Responses<ApiResult<Page<Track>>>()
        responses.succeed(Page(listOf(rec("a")), "c1"))
        responses.succeed(Page(listOf(rec("a"), rec("b"))))
        responses.fail()
        val vm = TracksViewModel(FakeErrorTranslator()) { cursor ->
            cursors += cursor
            responses.next()
        }
        collectAll(vm.uiState)
        vm.loadMore()
        vm.refresh()
        assertEquals(listOf(null, "c1", null), cursors)
        assertEquals(listOf("a", "b"), vm.uiState.value.items.map { it.id })
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
    }
}
