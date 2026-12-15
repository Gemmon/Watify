package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.tracks.SearchPage
import app.watify.data.tracks.TrackSort
import app.watify.ui.common.PLAYLIST_MAX_TRACKS
import app.watify.ui.common.SEARCH_MAX_LENGTH
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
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

    private fun TestScope.vm() =
        AddTracksViewModel("p1", tracks, playlists, FakeErrorTranslator()).also { collectAll(it.uiState) }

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
