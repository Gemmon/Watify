package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.SearchPage
import app.watify.data.tracks.TrackFilters
import app.watify.data.tracks.TrackSort
import app.watify.ui.common.PLAYLIST_MAX_TRACKS
import app.watify.ui.common.SEARCH_MAX_LENGTH
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakeTempoTickStore
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AddTracksViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val tracks = FakeTracksRepository()
    private val playlists = FakePlaylistsRepository()
    private val tick = FakeTempoTickStore()

    private fun TestScope.vm() =
        AddTracksViewModel("p1", tracks, playlists, FakeErrorTranslator(), tick).also { collectAll(it.uiState) }

    @Test
    fun `it starts with the newest tracks`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a")), "c1"))
        val vm = vm()
        assertEquals(TrackSort.New, tracks.listCalls.single().sort)
        assertEquals(listOf("a"), vm.uiState.value.results.map { it.id })
        assertNull(vm.uiState.value.submittedQuery)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `a phrase searches and an empty one shows the newest again`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a"))))
        tracks.searchResponses.succeed(SearchPage(Page(listOf(rec("b"))), emptyList()))
        tracks.listResponses.succeed(Page(listOf(rec("c"))))
        val vm = vm()
        vm.onQueryChange("house")
        vm.submit()
        assertEquals("house", tracks.searchCalls.single().query)
        assertEquals("house", vm.uiState.value.submittedQuery)
        assertEquals(listOf("b"), vm.uiState.value.results.map { it.id })
        vm.onQueryChange(" ")
        vm.submit()
        assertNull(vm.uiState.value.submittedQuery)
        assertEquals(listOf("c"), vm.uiState.value.results.map { it.id })
    }

    @Test
    fun `a chosen tempo filters once the slider rests, with and without a phrase`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a"))))
        tracks.listResponses.succeed(Page(listOf(rec("b"))))
        tracks.searchResponses.succeed(SearchPage(Page(listOf(rec("c"))), emptyList()))
        tracks.searchResponses.succeed(SearchPage(Page(listOf(rec("d"))), emptyList()))
        val around128 = TrackFilters(bpmMin = 118.0, bpmMax = 138.0)
        val vm = vm()
        vm.onTempoChange(90)
        vm.onTempoChange(128)
        assertEquals(1, tracks.listCalls.size)
        advanceUntilIdle()
        assertEquals(listOf(TrackFilters(), around128), tracks.listCalls.map { it.filters })
        assertEquals(listOf("b"), vm.uiState.value.results.map { it.id })
        assertEquals(128, vm.uiState.value.submittedTempo)

        vm.onQueryChange("house")
        vm.submit()
        assertEquals(around128, tracks.searchCalls.last().filters)

        vm.onAnyBpmChange(true)
        advanceUntilIdle()
        assertEquals("house", tracks.searchCalls.last().query)
        assertEquals(TrackFilters(), tracks.searchCalls.last().filters)
        assertNull(vm.uiState.value.submittedTempo)
        assertEquals(128, vm.uiState.value.tempo)
    }

    @Test
    fun `the tempo stays after a track is added`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a"))))
        tracks.listResponses.succeed(Page(listOf(rec("b"))))
        playlists.addTrackResponses.succeed(1)
        val vm = vm()
        vm.onTempoChange(128)
        advanceUntilIdle()
        vm.add(rec("b"))
        advanceUntilIdle()
        assertEquals(128, vm.uiState.value.chosenTempo)
        assertEquals(listOf("b"), vm.uiState.value.results.map { it.id })
        assertEquals(2, tracks.listCalls.size)
    }

    @Test
    fun `a late answer does not replace newer results`() = runTest {
        val newest = tracks.listResponses.enqueueGate()
        tracks.searchResponses.succeed(SearchPage(Page(listOf(rec("b"))), emptyList()))
        val vm = vm()
        vm.onQueryChange("house")
        vm.submit()
        newest.complete(ApiResult.Success(Page(listOf(rec("a")))))
        assertEquals(listOf("b"), vm.uiState.value.results.map { it.id })
    }

    @Test
    fun `a phrase that is too long is not sent`() = runTest {
        val vm = vm()
        vm.onQueryChange("x".repeat(SEARCH_MAX_LENGTH + 1))
        vm.submit()
        assertNotNull(vm.uiState.value.queryError)
        assertTrue(tracks.searchCalls.isEmpty())
    }

    @Test
    fun `an added track is announced`() = runTest {
        playlists.addTrackResponses.succeed(4)
        val vm = vm()
        val added = collectAll(vm.added)
        vm.add(rec("a"))
        assertEquals(listOf("addTrack(p1,a)"), playlists.calls)
        assertEquals(listOf("a"), added.map { it.id })
    }

    @Test
    fun `one track is added at a time`() = runTest {
        val vm = vm()
        vm.add(rec("a"))
        assertEquals("a", vm.uiState.value.addingId)
        vm.add(rec("b"))
        assertEquals(listOf("addTrack(p1,a)"), playlists.calls)
    }

    @Test
    fun `a track that is in the playlist may be added again`() = runTest {
        val vm = vm()
        vm.onPlaylist(setOf("a"), 1)
        assertEquals(setOf("a"), vm.uiState.value.presentIds)
        vm.add(rec("a"))
        assertEquals(listOf("addTrack(p1,a)"), playlists.calls)
    }

    @Test
    fun `nothing is added to a full playlist`() = runTest {
        val vm = vm()
        vm.onPlaylist(setOf("a"), PLAYLIST_MAX_TRACKS - 1)
        assertFalse(vm.uiState.value.isFull)
        vm.onPlaylist(setOf("a"), PLAYLIST_MAX_TRACKS)
        assertTrue(vm.uiState.value.isFull)
        vm.add(rec("b"))
        assertEquals(emptyList<String>(), playlists.calls)
    }

    @Test
    fun `a failed adding is shown and not announced`() = runTest {
        playlists.addTrackResponses.fail()
        val vm = vm()
        val added = collectAll(vm.added)
        vm.add(rec("a"))
        assertEquals(t(ApiFailure.Network), vm.uiState.value.addError)
        assertNull(vm.uiState.value.addingId)
        assertTrue(added.isEmpty())
    }
}
