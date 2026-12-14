package app.watify.ui.browse

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.BpmRange
import app.watify.data.tracks.GenreInfo
import app.watify.data.tracks.TrackFilters
import app.watify.data.tracks.TrackSort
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
import org.junit.Rule
import org.junit.Test

class BrowseViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val tracks = FakeTracksRepository()
    private val range = BpmRange("120 to 140", 120.0, 140.0, 4)

    private fun TestScope.vm() = BrowseViewModel(tracks, FakeErrorTranslator()).also { collectAll(it.uiState) }

    @Test
    fun `it starts with the newest tracks of every kind`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a"))))
        val vm = vm()
        val call = tracks.listCalls.single()
        assertEquals(TrackSort.New, call.sort)
        assertEquals(TrackFilters(), call.filters)
        assertEquals(listOf("a"), vm.uiState.value.tracks.items.map { it.id })
    }

    @Test
    fun `another genre drops the style and keeps the tempo`() = runTest {
        tracks.genresResponses.succeed(
            listOf(GenreInfo("Electronic", 5, listOf("House", "Techno")), GenreInfo("Rock", 2, listOf("Punk"))),
        )
        val vm = vm()
        vm.selectRange(range)
        vm.selectGenre("Electronic")
        assertEquals(listOf("House", "Techno"), vm.uiState.value.styles)
        vm.selectStyle("House")
        assertEquals(
            TrackFilters(genre = "Electronic", style = "House", bpmMin = 120.0, bpmMax = 140.0),
            tracks.listCalls.last().filters,
        )
        vm.selectGenre("Rock")
        assertEquals(TrackFilters(genre = "Rock", bpmMin = 120.0, bpmMax = 140.0), tracks.listCalls.last().filters)
        assertEquals(listOf("Punk"), vm.uiState.value.styles)
    }

    @Test
    fun `no tempo range takes the limits away`() = runTest {
        val vm = vm()
        vm.selectRange(range)
        vm.selectRange(null)
        assertEquals(TrackFilters(), tracks.listCalls.last().filters)
    }

    @Test
    fun `the next page keeps the filters and the order`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a"))))
        tracks.listResponses.succeed(Page(listOf(rec("b"))))
        tracks.listResponses.succeed(Page(listOf(rec("c")), "c1"))
        val vm = vm()
        vm.selectGenre("Rock")
        vm.selectSort(TrackSort.Popular)
        assertEquals(listOf("c"), vm.uiState.value.tracks.items.map { it.id })
        vm.loadMore()
        val last = tracks.listCalls.last()
        assertEquals("c1", last.cursor)
        assertEquals(TrackSort.Popular, last.sort)
        assertEquals("Rock", last.filters.genre)
    }

    @Test
    fun `an answer for the old filter is dropped`() = runTest {
        val old = tracks.listResponses.enqueueGate()
        tracks.listResponses.succeed(Page(listOf(rec("rock"))))
        val vm = vm()
        vm.selectGenre("Rock")
        old.complete(ApiResult.Success(Page(listOf(rec("any")))))
        assertEquals(listOf("rock"), vm.uiState.value.tracks.items.map { it.id })
    }

    @Test
    fun `a failed list can be tried again`() = runTest {
        tracks.listResponses.fail()
        tracks.listResponses.succeed(Page(listOf(rec("a"))))
        val vm = vm()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.tracks.error)
        vm.retry()
        assertEquals(listOf("a"), vm.uiState.value.tracks.items.map { it.id })
    }
}
