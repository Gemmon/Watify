package app.watify.ui.search

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.FoundUser
import app.watify.data.tracks.SearchPage
import app.watify.data.tracks.SearchSort
import app.watify.data.tracks.TrackFilters
import app.watify.ui.common.SEARCH_MAX_LENGTH
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class SearchViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val tracks = FakeTracksRepository()

    private fun TestScope.vm() = SearchViewModel(tracks, FakeErrorTranslator()).also { collectAll(it.uiState) }

    private fun found(vararg ids: String, next: String? = null, users: List<FoundUser> = emptyList()) =
        SearchPage(Page(ids.map { rec(it) }, next), users)

    private val SearchViewModel.ids get() = uiState.value.results.items.map { it.id }

    @Test
    fun `nothing is searched before the user asks`() = runTest {
        val vm = vm()
        vm.onFormChange { it.copy(query = "house") }
        assertEquals(0, tracks.searchCalls.size)
        assertNull(vm.uiState.value.submitted)
    }

    @Test
    fun `a search sends the phrase, the filters and the order`() = runTest {
        tracks.searchResponses.succeed(found("a", users = listOf(FoundUser("u1", "Jan"))))
        val vm = vm()
        vm.onFormChange { it.copy(query = " house ", genre = "Electronic", sort = SearchSort.Popular) }
        vm.submit()
        val call = tracks.searchCalls.single()
        assertEquals("house", call.query)
        assertEquals(TrackFilters(genre = "Electronic"), call.filters)
        assertEquals(SearchSort.Popular, call.sort)
        assertNull(call.cursor)
        assertEquals(listOf("a"), vm.ids)
        assertEquals(listOf(FoundUser("u1", "Jan")), vm.uiState.value.users)
        assertNotNull(vm.uiState.value.submitted)
    }

    @Test
    fun `filters work without a phrase`() = runTest {
        val vm = vm()
        vm.onFormChange { it.copy(query = "  ", genre = "Rock") }
        vm.submit()
        assertNull(tracks.searchCalls.single().query)
    }

    @Test
    fun `a phrase that is too long is not sent`() = runTest {
        val vm = vm()
        vm.onFormChange { it.copy(query = "x".repeat(SEARCH_MAX_LENGTH + 1)) }
        vm.submit()
        assertNotNull(vm.uiState.value.queryError)
        assertEquals(0, tracks.searchCalls.size)
    }

    @Test
    fun `the next page belongs to the submitted phrase and keeps the found users`() = runTest {
        tracks.searchResponses.succeed(found("a", next = "c1", users = listOf(FoundUser("u1", "Jan"))))
        tracks.searchResponses.succeed(found("a", "b"))
        val vm = vm()
        vm.onFormChange { it.copy(query = "house") }
        vm.submit()
        vm.onFormChange { it.copy(query = "something else") }
        vm.loadMore()
        assertEquals("house", tracks.searchCalls.last().query)
        assertEquals("c1", tracks.searchCalls.last().cursor)
        assertEquals(listOf("a", "b"), vm.ids)
        assertEquals(listOf(FoundUser("u1", "Jan")), vm.uiState.value.users)
    }

    @Test
    fun `a late answer to an older search is dropped`() = runTest {
        val old = tracks.searchResponses.enqueueGate()
        tracks.searchResponses.succeed(found("new", users = listOf(FoundUser("u2", "Bob"))))
        val vm = vm()
        vm.onFormChange { it.copy(query = "one") }
        vm.submit()
        vm.onFormChange { it.copy(query = "two") }
        vm.submit()
        old.complete(ApiResult.Success(found("old", users = listOf(FoundUser("u1", "Jan")))))
        assertEquals(listOf("new"), vm.ids)
        assertEquals(listOf(FoundUser("u2", "Bob")), vm.uiState.value.users)
    }

    @Test
    fun `a failed search can be tried again`() = runTest {
        tracks.searchResponses.fail()
        tracks.searchResponses.succeed(found("a"))
        val vm = vm()
        vm.onFormChange { it.copy(query = "house") }
        vm.submit()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.results.error)
        vm.retry()
        assertEquals(listOf("a"), vm.ids)
    }

    @Test
    fun `clearing the filters keeps the phrase`() = runTest {
        val vm = vm()
        vm.onFormChange { it.copy(query = "house", genre = "Rock", note = "F", scale = "minor") }
        vm.clearFilters()
        assertEquals("house", vm.uiState.value.form.query)
        assertEquals(0, vm.uiState.value.form.filterCount)
        assertEquals(TrackFilters(), vm.uiState.value.form.filters)
    }

    @Test
    fun `an end of the tempo slider means no limit on that side`() {
        assertEquals(TrackFilters(), SearchForm().filters)
        val fast = SearchForm(bpm = 100f..BPM_DOMAIN.endInclusive).filters
        assertEquals(TrackFilters(bpmMin = 100.0), fast)
        val slow = SearchForm(bpm = BPM_DOMAIN.start..100f).filters
        assertEquals(TrackFilters(bpmMax = 100.0), slow)
    }

    @Test
    fun `a key is a note with its scale`() {
        assertEquals("F minor", SearchForm(note = "F", scale = "minor").filters.key)
        assertNull("a scale alone is no key", SearchForm(scale = "minor").filters.key)
    }

    @Test
    fun `the phrase and the order are not counted as filters`() {
        assertEquals(0, SearchForm(query = "house", sort = SearchSort.New).filterCount)
        assertEquals(1, SearchForm(genre = "Rock").filterCount)
    }
}
