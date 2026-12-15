package app.watify.ui.track

import app.watify.core.ApiFailure
import app.watify.data.Page
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.playlist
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

class AddToPlaylistViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val playlists = FakePlaylistsRepository()
    private val tracks = FakeTracksRepository()
    private val announced = mutableListOf<Pair<String, String>>()

    private fun TestScope.vm(account: FakeAccountRepository = FakeAccountRepository(JAN_IN)) = AddToPlaylistViewModel(
        "t1", playlists, tracks, account, FakeErrorTranslator(),
        onAdded = { playlistId, track -> announced += playlistId to track.id },
    ).also { collectAll(it.uiState) }

    private val changes get() = playlists.calls.filter { !it.startsWith("mine(") }

    @Test
    fun `a guest has no sheet`() = runTest {
        val vm = vm(FakeAccountRepository())
        assertFalse(vm.uiState.value.isAvailable)
        vm.open()
        assertEquals(emptyList<String>(), playlists.calls)
    }

    @Test
    fun `opening reads the own playlists`() = runTest {
        playlists.mineResponses.succeed(Page(listOf(playlist("p1")), "c1"))
        playlists.mineResponses.succeed(Page(listOf(playlist("p2"))))
        val vm = vm()
        assertTrue(vm.uiState.value.isAvailable)
        vm.open()
        assertTrue(vm.uiState.value.isOpen)
        vm.loadMore()
        assertEquals(listOf("mine(null)", "mine(c1)"), playlists.calls)
        assertEquals(listOf("p1", "p2"), vm.uiState.value.playlists.items.map { it.id })
        vm.close()
        assertFalse(vm.uiState.value.isOpen)
    }

    @Test
    fun `adding marks the playlist and tells the rest of the app`() = runTest {
        playlists.mineResponses.succeed(Page(listOf(playlist("p1"), playlist("p2"))))
        playlists.addTrackResponses.succeed(0)
        tracks.getResponses.succeed(rec("t1"))
        val vm = vm()
        vm.open()
        vm.add("p1")
        assertEquals(listOf("addTrack(p1,t1)"), changes)
        assertEquals(setOf("p1"), vm.uiState.value.addedTo)
        assertNull(vm.uiState.value.addingTo)
        assertEquals(listOf("p1" to "t1"), announced)
    }

    @Test
    fun `one adding at a time`() = runTest {
        playlists.mineResponses.succeed(Page(listOf(playlist("p1"), playlist("p2"))))
        val vm = vm()
        vm.open()
        vm.add("p1")
        assertEquals("p1", vm.uiState.value.addingTo)
        vm.add("p2")
        assertEquals(listOf("addTrack(p1,t1)"), changes)
    }

    @Test
    fun `a failed adding marks nothing`() = runTest {
        playlists.mineResponses.succeed(Page(listOf(playlist("p1"))))
        playlists.addTrackResponses.fail()
        tracks.getResponses.succeed(rec("t1"))
        val vm = vm()
        vm.open()
        vm.add("p1")
        assertEquals(t(ApiFailure.Network), vm.uiState.value.addError)
        assertTrue(vm.uiState.value.addedTo.isEmpty())
        assertTrue(announced.isEmpty())
    }

    @Test
    fun `a new public playlist gets the track`() = runTest {
        playlists.mineResponses.succeed(Page(emptyList()))
        playlists.createResponses.succeed(playlist("p9"))
        playlists.addTrackResponses.succeed(0)
        tracks.getResponses.succeed(rec("t1"))
        val vm = vm()
        vm.open()
        vm.onNewTitleChange(" Mix ")
        vm.createAndAdd()
        assertEquals(listOf("create(Mix,Public)", "addTrack(p9,t1)"), changes)
        assertEquals(setOf("p9"), vm.uiState.value.addedTo)
        assertFalse(vm.uiState.value.isCreating)
    }

    @Test
    fun `a wrong title creates nothing`() = runTest {
        val vm = vm()
        vm.open()
        vm.onNewTitleChange("x".repeat(101))
        vm.createAndAdd()
        assertNotNull(vm.uiState.value.newTitleError)
        assertEquals(emptyList<String>(), changes)
    }

    @Test
    fun `when creating fails nothing is added`() = runTest {
        playlists.mineResponses.succeed(Page(emptyList()))
        playlists.createResponses.fail()
        val vm = vm()
        vm.open()
        vm.onNewTitleChange("Mix")
        vm.createAndAdd()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.createError)
        assertEquals(listOf("create(Mix,Public)"), changes)
    }
}
