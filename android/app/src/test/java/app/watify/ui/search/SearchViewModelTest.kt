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
import app.watify.ui.testing.FakeTempoTickStore
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SearchViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val tracks = FakeTracksRepository()
    private val tick = FakeTempoTickStore()

    private fun TestScope.vm() = SearchViewModel(tracks, FakeErrorTranslator(), tick).also { collectAll(it.uiState) }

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

    private fun TestScope.type(vm: SearchViewModel, text: String) {
        text.indices.forEach { end ->
            vm.onQueryChange(text.substring(0, end + 1))
            advanceTimeBy(TYPING_PAUSE_MS / 3)
        }
    }

    private fun TestScope.pause() {
        advanceTimeBy(TYPING_PAUSE_MS)
        runCurrent()
    }

    @Test
    fun `typing sends one request after the pause, not one per key`() = runTest {
        tracks.searchResponses.succeed(found("a", users = listOf(FoundUser("u1", "Jan"))))
        val vm = vm()
        type(vm, "house")
        assertEquals("nothing while the keys come", 0, tracks.searchCalls.size)
        assertEquals("house", vm.uiState.value.form.query)
        pause()
        assertEquals("house", tracks.searchCalls.single().query)
        assertEquals(listOf("a"), vm.ids)
        assertEquals(listOf(FoundUser("u1", "Jan")), vm.uiState.value.users)
    }

    @Test
    fun `a newer query cancels the older request, and the results shown stay meanwhile`() = runTest {
        tracks.searchResponses.succeed(found("first"))
        val old = tracks.searchResponses.enqueueGate()
        val new = tracks.searchResponses.enqueueGate()
        val vm = vm()
        type(vm, "ho")
        pause()
        assertEquals(listOf("first"), vm.ids)
        type(vm, "hou")
        pause()
        assertEquals("hou", tracks.searchCalls.last().query)
        assertEquals("the shown results stay while the next load", listOf("first"), vm.ids)
        assertTrue(vm.uiState.value.results.isLoading)
        type(vm, "house")
        pause()
        assertEquals("house", tracks.searchCalls.last().query)
        old.complete(ApiResult.Success(found("old")))
        assertEquals("the older answer is dropped", listOf("first"), vm.ids)
        new.complete(ApiResult.Success(found("new")))
        assertEquals(listOf("new"), vm.ids)
        assertEquals(3, tracks.searchCalls.size)
    }

    @Test
    fun `the search action searches at once, and the pause after it sends nothing more`() = runTest {
        tracks.searchResponses.succeed(found("a"))
        val vm = vm()
        vm.onQueryChange("house")
        vm.submit()
        assertEquals("house", tracks.searchCalls.single().query)
        pause()
        assertEquals(1, tracks.searchCalls.size)
    }

    @Test
    fun `typing keeps the filters and order of the last search, and the panel waits for Search`() = runTest {
        tracks.searchResponses.succeed(found("a"))
        tracks.searchResponses.succeed(found("b"))
        val vm = vm()
        vm.onFormChange { it.copy(genre = "Rock", sort = SearchSort.New) }
        vm.submit()
        vm.onFormChange { it.copy(genre = "Jazz") }
        type(vm, "live")
        pause()
        val call = tracks.searchCalls.last()
        assertEquals("live", call.query)
        assertEquals(TrackFilters(genre = "Rock"), call.filters)
        assertEquals(SearchSort.New, call.sort)
    }

    @Test
    fun `emptying the phrase shows what an empty search shows`() = runTest {
        tracks.searchResponses.succeed(found("a"))
        val vm = vm()
        type(vm, "ho")
        pause()
        assertNotNull(vm.uiState.value.submitted)
        vm.onQueryChange("")
        pause()
        assertNull(vm.uiState.value.submitted)
        assertEquals(emptyList<String>(), vm.ids)
        assertEquals(1, tracks.searchCalls.size)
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
        assertEquals(0, vm.uiState.value.form.activeFilters.size)
        assertEquals(TrackFilters(), vm.uiState.value.form.filters)
    }

    @Test
    fun `any BPM is on until the slider moves, and then it looks 10 BPM to both sides`() {
        assertEquals(TrackFilters(), SearchForm().filters)
        val moved = SearchForm().withTempo(128)
        assertFalse(moved.anyBpm)
        assertEquals(TrackFilters(bpmMin = 118.0, bpmMax = 138.0), moved.filters)
    }

    @Test
    fun `the ends of the slider are tempos, not open limits`() {
        assertEquals(TrackFilters(bpmMin = 30.0, bpmMax = 50.0), SearchForm().withTempo(40).filters)
        assertEquals(TrackFilters(bpmMin = 210.0, bpmMax = 230.0), SearchForm().withTempo(220).filters)
        assertEquals(220, SearchForm().withTempo(400).tempo)
    }

    @Test
    fun `turning any BPM off by hand takes the tempo the slider rests on`() {
        val off = SearchForm(tempo = 96).copy(anyBpm = false)
        assertEquals(TrackFilters(bpmMin = 86.0, bpmMax = 106.0), off.filters)
        assertEquals(1, off.activeFilters.size)
        val backOn = off.copy(anyBpm = true)
        assertEquals(TrackFilters(), backOn.filters)
        assertEquals("the slider stays where it was", 96, backOn.tempo)
    }

    @Test
    fun `a search sends the limits around the tempo`() = runTest {
        tracks.searchResponses.succeed(found("a"))
        val vm = vm()
        vm.onFormChange { it.withTempo(100) }
        vm.submit()
        assertEquals(TrackFilters(bpmMin = 90.0, bpmMax = 110.0), tracks.searchCalls.single().filters)
    }

    @Test
    fun `clearing the filters turns any BPM on and leaves the slider where it is`() = runTest {
        val vm = vm()
        vm.onFormChange { it.withTempo(140) }
        vm.clearFilters()
        assertTrue(vm.uiState.value.form.anyBpm)
        assertEquals(140, vm.uiState.value.form.tempo)
    }

    @Test
    fun `the ticking is on by default and the stored choice is kept`() = runTest {
        tick.stored = false
        val vm = vm()
        assertFalse(vm.uiState.value.tick)
        vm.setTick(true)
        assertTrue(vm.uiState.value.tick)
        assertEquals(listOf(true), tick.setCalls)
    }

    @Test
    fun `a key is a note with its scale`() {
        assertEquals("F minor", SearchForm(note = "F", scale = "minor").filters.key)
        assertNull("a scale alone is no key", SearchForm(scale = "minor").filters.key)
    }

    @Test
    fun `the phrase and the order are not counted as filters`() {
        assertEquals(0, SearchForm(query = "house", sort = SearchSort.New).activeFilters.size)
        assertEquals(1, SearchForm(genre = "Rock").activeFilters.size)
    }

    @Test
    fun `the note and the scale are one filter`() {
        val form = SearchForm(genre = "Rock", note = "F", scale = MINOR).withTempo(100)
        assertEquals(listOf(SearchFilter.Genre, SearchFilter.Tempo, SearchFilter.Key), form.activeFilters)
        assertEquals(TrackFilters(genre = "Rock", bpmMin = 90.0, bpmMax = 110.0), form.without(SearchFilter.Key).filters)
        assertEquals(100, form.without(SearchFilter.Tempo).tempo)
    }

    @Test
    fun `taking a filter away searches again at once`() = runTest {
        tracks.searchResponses.succeed(found("a"))
        tracks.searchResponses.succeed(found("a", "b"))
        val vm = vm()
        vm.onFormChange { it.copy(query = "house", genre = "Rock", note = "F") }
        vm.submit()
        vm.removeFilter(SearchFilter.Genre)
        assertEquals(listOf(TrackFilters(genre = "Rock", key = "F"), TrackFilters(key = "F")), tracks.searchCalls.map { it.filters })
        assertEquals("house", tracks.searchCalls.last().query)
        assertEquals(listOf("a", "b"), vm.ids)
    }

    @Test
    fun `clearing every filter of a search without a phrase ends it`() = runTest {
        tracks.searchResponses.succeed(found("a"))
        val vm = vm()
        vm.onFormChange { it.copy(genre = "Rock") }
        vm.submit()
        vm.clearFilters()
        assertEquals(1, tracks.searchCalls.size)
        assertNull(vm.uiState.value.submitted)
        assertTrue(vm.ids.isEmpty())
    }

    @Test
    fun `a filter taken away before the first search does not start one`() = runTest {
        val vm = vm()
        vm.onFormChange { it.copy(genre = "Rock") }
        vm.removeFilter(SearchFilter.Genre)
        assertNull(vm.uiState.value.form.genre)
        assertEquals(0, tracks.searchCalls.size)
    }
}
