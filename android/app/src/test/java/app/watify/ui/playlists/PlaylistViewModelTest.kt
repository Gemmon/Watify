package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistVisibility
import app.watify.data.users.UserNames
import app.watify.ui.testing.BOB
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.playlist
import app.watify.ui.testing.problem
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

/** Rules Y. The playlist p1 belongs to u1 (JAN). */
class PlaylistViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val playlists = FakePlaylistsRepository()

    /** Positions 1, 2, 4, 5 and 6 are tracks this viewer may not see. */
    private val entries = listOf(0 to "a", 3 to "b", 7 to "c").map { (position, id) -> PlaylistEntry(position, rec(id)) }

    private fun TestScope.vm(
        account: FakeAccountRepository = FakeAccountRepository(JAN_IN),
        startAdding: Boolean = false,
    ) = PlaylistViewModel(
        "p1", playlists, UserNames { ids -> ids.associateWith { "Name $it" } }, account, FakeErrorTranslator(), startAdding,
    ).also { collectAll(it.uiState) }

    private fun prepare(playlist: Playlist = playlist("p1", trackCount = 8), list: List<PlaylistEntry> = entries) {
        // The playlist itself may be read again with its entries.
        repeat(3) { playlists.getResponses.succeed(playlist) }
        playlists.entriesResponses.succeed(list)
    }

    /** Calls that change something. */
    private val changes get() = playlists.calls.filter { !it.startsWith("get(") && !it.startsWith("entries(") }
    private val entryReads get() = playlists.calls.count { it == "entries(p1)" }

    @Test
    fun `it shows the playlist, its entries and its owner`() = runTest {
        prepare()
        val state = vm().uiState.value
        assertFalse(state.isLoading)
        assertEquals("p1", state.playlist?.id)
        assertEquals(entries, state.entries)
        assertEquals("Name u1", state.ownerName)
        assertTrue(state.isOwner)
        assertTrue(state.canEdit)
    }

    @Test
    fun `a playlist that does not exist is not an error to try again`() = runTest {
        playlists.getResponses.fail(problem(404, "not-found"))
        playlists.entriesResponses.fail(problem(404, "not-found"))
        val state = vm().uiState.value
        assertTrue(state.notFound)
        assertNull(state.error)
        assertFalse(state.isLoading)
    }

    @Test
    fun `a failed load can be tried again`() = runTest {
        playlists.getResponses.fail()
        playlists.entriesResponses.fail()
        val vm = vm()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertFalse(vm.uiState.value.notFound)
        // The entries may not have been asked for after the first failure, so there can be one answer left.
        repeat(2) { prepare() }
        vm.retry()
        if (vm.uiState.value.error != null || vm.uiState.value.entriesError != null) vm.retry()
        assertEquals("p1", vm.uiState.value.playlist?.id)
        assertEquals(entries, vm.uiState.value.entries)
    }

    @Test
    fun `moving up swaps with the visible neighbour above`() = runTest {
        prepare()
        vm().moveUp(7)
        assertEquals(listOf("move(p1,7,3)"), changes)
    }

    @Test
    fun `moving down swaps with the visible neighbour below`() = runTest {
        prepare()
        vm().moveDown(0)
        assertEquals(listOf("move(p1,0,3)"), changes)
    }

    @Test
    fun `the ends of the list do not move further`() = runTest {
        prepare()
        val vm = vm()
        vm.moveUp(0)
        vm.moveDown(7)
        assertEquals(emptyList<String>(), changes)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `a dragged entry shows in its new place at once and is sent by positions`() = runTest {
        prepare()
        val sent = playlists.moveResponses.enqueueGate()
        val vm = vm()
        vm.moveTo(from = 7, to = 0)
        assertEquals(listOf("move(p1,7,0)"), changes)
        assertEquals(listOf(7, 0, 3), vm.uiState.value.entries.map { it.position })
        assertTrue(vm.uiState.value.isBusy)
        // A second drag waits for the list to be read again.
        vm.moveTo(from = 0, to = 3)
        assertEquals(1, changes.size)
        sent.complete(ApiResult.Success(Unit))
    }

    @Test
    fun `a drag onto itself or to an unknown position changes nothing`() = runTest {
        prepare()
        val vm = vm()
        vm.moveTo(from = 3, to = 3)
        vm.moveTo(from = 3, to = 42)
        assertEquals(emptyList<String>(), changes)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `an entry is removed by its position`() = runTest {
        prepare()
        vm().remove(7)
        assertEquals(listOf("removeAt(p1,7)"), changes)
    }

    @Test
    fun `the next change waits until the list is read again`() = runTest {
        prepare()
        val removed = playlists.removeAtResponses.enqueueGate()
        val fresh = playlists.entriesResponses.enqueueGate()
        val vm = vm()
        vm.remove(0)
        assertTrue(vm.uiState.value.isBusy)
        vm.remove(3)
        removed.complete(ApiResult.Success(Unit))
        assertEquals(2, entryReads)
        assertTrue(vm.uiState.value.isBusy)
        vm.moveUp(7)
        assertEquals(listOf("removeAt(p1,0)"), changes)

        val after = listOf(PlaylistEntry(2, rec("b")), PlaylistEntry(6, rec("c")))
        fresh.complete(ApiResult.Success(after))
        assertFalse(vm.uiState.value.isBusy)
        assertEquals(after, vm.uiState.value.entries)
        vm.moveUp(6)
        assertEquals("move(p1,6,2)", changes.last())
    }

    @Test
    fun `a failed change is shown`() = runTest {
        prepare()
        playlists.moveResponses.fail()
        playlists.entriesResponses.succeed(entries)
        val vm = vm()
        vm.moveDown(0)
        assertEquals(t(ApiFailure.Network), vm.uiState.value.entriesError)
        assertEquals(entries, vm.uiState.value.entries)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `a track added by the panel reads the list again`() = runTest {
        prepare()
        val vm = vm()
        vm.onTrackAdded()
        assertEquals(2, entryReads)
        assertTrue(vm.uiState.value.isBusy)
        vm.remove(0)
        assertEquals(emptyList<String>(), changes)
    }

    private fun TestScope.tryEveryChange(vm: PlaylistViewModel) {
        vm.moveUp(3)
        vm.moveDown(3)
        vm.remove(3)
        vm.startEdit()
        vm.onTitleChange("Other")
        vm.save()
        vm.requestDelete()
        vm.confirmDelete()
    }

    @Test
    fun `somebody else cannot change a playlist`() = runTest {
        prepare()
        val vm = vm(FakeAccountRepository(SessionState.LoggedIn(BOB)))
        assertFalse(vm.uiState.value.isOwner)
        assertFalse(vm.uiState.value.canEdit)
        tryEveryChange(vm)
        assertEquals(emptyList<String>(), changes)
    }

    @Test
    fun `a guest cannot change a playlist`() = runTest {
        prepare()
        val vm = vm(FakeAccountRepository(), startAdding = true)
        assertFalse(vm.uiState.value.canEdit)
        assertFalse(vm.uiState.value.isAddingTracks)
        tryEveryChange(vm)
        assertEquals(emptyList<String>(), changes)
    }

    @Test
    fun `a playlist taken down by a moderator cannot be changed by its owner`() = runTest {
        prepare(playlist("p1", isRemoved = true))
        val vm = vm()
        assertTrue(vm.uiState.value.isOwner)
        assertFalse(vm.uiState.value.canEdit)
        vm.openAddTracks()
        assertFalse(vm.uiState.value.isAddingTracks)
        tryEveryChange(vm)
        assertEquals(emptyList<String>(), changes)
    }

    @Test
    fun `saving sends the new title and visibility`() = runTest {
        prepare()
        playlists.updateResponses.succeed(playlist("p1", title = "New", visibility = PlaylistVisibility.Private))
        val vm = vm()
        vm.startEdit()
        assertTrue(vm.uiState.value.isEditing)
        assertEquals("Playlist p1", vm.uiState.value.titleDraft)
        vm.onTitleChange(" New ")
        vm.onVisibilityChange(PlaylistVisibility.Private)
        vm.save()
        assertEquals(listOf("update(p1,New,Private)"), changes)
        assertFalse(vm.uiState.value.isEditing)
        assertEquals("New", vm.uiState.value.playlist?.title)
        assertEquals(PlaylistVisibility.Private, vm.uiState.value.playlist?.visibility)
        assertEquals(entries, vm.uiState.value.entries)
    }

    @Test
    fun `a wrong title is not saved`() = runTest {
        prepare()
        val vm = vm()
        vm.startEdit()
        for (title in listOf(" ", "x".repeat(101))) {
            vm.onTitleChange(title)
            vm.save()
            assertNotNull(vm.uiState.value.titleError)
        }
        assertEquals(emptyList<String>(), changes)
        assertTrue(vm.uiState.value.isEditing)
    }

    @Test
    fun `a failed save keeps the form open`() = runTest {
        prepare()
        playlists.updateResponses.fail()
        val vm = vm()
        vm.startEdit()
        vm.onTitleChange("New")
        vm.save()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.saveError)
        assertTrue(vm.uiState.value.isEditing)
        assertEquals("New", vm.uiState.value.titleDraft)
        assertEquals("Playlist p1", vm.uiState.value.playlist?.title)
    }

    @Test
    fun `deleting asks first and then leaves`() = runTest {
        prepare(playlist("p1", title = "Mix"))
        playlists.deleteResponses.succeed(Unit)
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.requestDelete()
        assertTrue(vm.uiState.value.confirmDelete)
        vm.cancelDelete()
        assertFalse(vm.uiState.value.confirmDelete)
        assertEquals(emptyList<String>(), changes)
        vm.requestDelete()
        vm.confirmDelete()
        assertEquals(listOf("delete(p1)"), changes)
        assertEquals(listOf<PlaylistEffect>(PlaylistEffect.Deleted("Mix")), effects)
    }

    @Test
    fun `a failed delete stays on the screen`() = runTest {
        prepare()
        playlists.deleteResponses.fail()
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.requestDelete()
        vm.confirmDelete()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.deleteError)
        assertFalse(vm.uiState.value.isDeleting)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `a new playlist opens the panel for adding by itself`() = runTest {
        prepare(list = emptyList())
        val vm = vm(startAdding = true)
        assertTrue(vm.uiState.value.isAddingTracks)
        vm.closeAddTracks()
        assertFalse(vm.uiState.value.isAddingTracks)
    }

    @Test
    fun `a failed refresh keeps what is shown`() = runTest {
        prepare()
        playlists.getResponses.fail()
        playlists.entriesResponses.fail()
        val vm = vm()
        vm.refresh()
        assertEquals("p1", vm.uiState.value.playlist?.id)
        assertEquals(entries, vm.uiState.value.entries)
        assertFalse(vm.uiState.value.isRefreshing)
    }
}
