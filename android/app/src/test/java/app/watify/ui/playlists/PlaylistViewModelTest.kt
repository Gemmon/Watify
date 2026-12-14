package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.playlists.Playlist
import app.watify.ui.testing.ADMIN
import app.watify.ui.testing.BOB
import app.watify.ui.testing.E_DELETED
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.entry
import app.watify.ui.testing.pl
import app.watify.ui.testing.t
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** PV1–PV14 i PO1–PO6 w docs/mobile-spec.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val pid = "p1"
    private val repo = FakePlaylistsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private val e1 = entry(1)
    private val e2 = entry(2)
    private val e3 = entry(3)
    private val e4 = entry(4)

    private fun TestScope.create(
        session: SessionState = SessionState.LoggedIn(JAN),
        playlist: Playlist? = pl("u1", listOf(e1, e2, e3)),
        startAdding: Boolean = false,
    ): PlaylistViewModel {
        account.session.value = session
        if (playlist != null) repo.getResponses.enqueue(ApiResult.Success(playlist))
        val vm = PlaylistViewModel(pid, repo, account, FakeErrorTranslator(), startAdding)
        advanceUntilIdle()
        return vm
    }

    private val PlaylistViewModel.items get() = uiState.value.playlist!!.items

    // --- PV1–PV5: ładowanie ---

    @Test
    fun `PV1 utworzenie VM pobiera playliste`() = runTest {
        repo.getResponses.enqueueGate()
        val vm = create(playlist = null)
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(pid), repo.getCalls)
    }

    @Test
    fun `PV2 sukces`() = runTest {
        val vm = create()
        val s = vm.uiState.value
        assertEquals(pl("u1", listOf(e1, e2, e3)), s.playlist)
        assertFalse(s.isLoading)
        assertFalse(s.notFound)
        assertNull(s.error)
    }

    @Test
    fun `PV3 404`() = runTest {
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Http(404, """{"detail":"Playlist not found"}""")))
        val s = create(playlist = null).uiState.value
        assertTrue(s.notFound)
        assertFalse(s.isLoading)
        assertNull(s.error)
    }

    @Test
    fun `PV4 inna porazka, potem retry`() = runTest {
        val f = ApiFailure.Http(500, null)
        repo.getResponses.enqueue(ApiResult.Failure(f))
        val vm = create(playlist = null)
        var s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)
        assertFalse(s.notFound)

        val gate = repo.getResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.error)
        assertTrue(s.isLoading)
        assertEquals(listOf(pid, pid), repo.getCalls)

        gate.complete(ApiResult.Success(pl("u1")))
        advanceUntilIdle()
        assertEquals(pl("u1"), vm.uiState.value.playlist)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `PV4 retry bez bledu ignorowane`() = runTest {
        val vm = create()
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf(pid), repo.getCalls)
    }

    @Test
    fun `PV5 refresh zastepuje playliste`() = runTest {
        val vm = create()
        val gate = repo.getResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isRefreshing)
        assertEquals(listOf(pid, pid), repo.getCalls)

        val fresh = pl("u1", listOf(e3, e1), name = "Nowa")
        gate.complete(ApiResult.Success(fresh))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(fresh, s.playlist)
        assertFalse(s.isRefreshing)
    }

    @Test
    fun `PV5 porazka refresh - itemsError, playlista bez zmian`() = runTest {
        val vm = create()
        val f = ApiFailure.Network
        repo.getResponses.enqueue(ApiResult.Failure(f))
        vm.refresh()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(pl("u1", listOf(e1, e2, e3)), s.playlist)
        assertEquals(t(f), s.itemsError)
        assertFalse(s.isRefreshing)
    }

    @Test
    fun `PV5 404 przy refresh - notFound`() = runTest {
        val vm = create()
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Http(404, null)))
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.notFound)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun `PV5 refresh w trakcie ladowania ignorowane`() = runTest {
        repo.getResponses.enqueueGate()
        val vm = create(playlist = null)
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(pid), repo.getCalls)
    }

    @Test
    fun `PV5 refresh w trakcie odswiezania ignorowane`() = runTest {
        val vm = create()
        repo.getResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(pid, pid), repo.getCalls)
    }

    @Test
    fun `PV5 refresh przy isBusy ignorowane`() = runTest {
        val vm = create()
        repo.removeItemResponses.enqueueGate()
        vm.removeItem(e2.id)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isBusy)
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf(pid), repo.getCalls)
    }

    // --- PV6–PV8: uprawnienia i panel ---

    @Test
    fun `PV6 uprawnienia wg sesji`() = runTest {
        val cases = listOf(
            SessionState.LoggedIn(JAN) to (true to true),
            SessionState.LoggedIn(BOB) to (false to false),
            SessionState.LoggedIn(ADMIN) to (false to true),
            SessionState.Guest to (false to false),
            SessionState.Loading to (false to false),
        )
        for ((session, expected) in cases) {
            val vm = create(session, pl("u1"))
            val s = vm.uiState.value
            assertEquals("$session canEdit", expected.first, s.canEdit)
            assertEquals("$session canDelete", expected.second, s.canDelete)
        }
    }

    @Test
    fun `PV6 przeliczane przy zmianie sesji`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN), pl("u1"))
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertFalse(vm.uiState.value.canEdit)
        assertFalse(vm.uiState.value.canDelete)

        account.session.value = SessionState.LoggedIn(ADMIN)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.canEdit)
        assertTrue(vm.uiState.value.canDelete)

        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canEdit)
        assertTrue(vm.uiState.value.canDelete)
    }

    @Test
    fun `PV6 przeliczane po wczytaniu playlisty`() = runTest {
        val gate = repo.getResponses.enqueueGate()
        val vm = create(SessionState.LoggedIn(JAN), playlist = null)
        assertFalse(vm.uiState.value.canEdit)
        assertFalse(vm.uiState.value.canDelete)

        gate.complete(ApiResult.Success(pl("u1")))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canEdit)
        assertTrue(vm.uiState.value.canDelete)
    }

    @Test
    fun `PV7 utrata canEdit zamyka edycje i panel`() = runTest {
        val vm = create()
        vm.startEdit()
        vm.openAddRecordings()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isEditing)
        assertTrue(vm.uiState.value.isAddingRecordings)

        account.session.value = SessionState.LoggedIn(BOB)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.isEditing)
        assertFalse(s.isAddingRecordings)
    }

    @Test
    fun `PV7 utrata canDelete zamyka potwierdzenie usuwania`() = runTest {
        val vm = create()
        vm.requestDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.confirmDelete)

        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertFalse(vm.uiState.value.confirmDelete)
    }

    @Test
    fun `PV8 startAdding otwiera panel od poczatku`() = runTest {
        repo.getResponses.enqueueGate()
        val vm = create(playlist = null, startAdding = true)
        assertTrue(vm.uiState.value.isAddingRecordings)
    }

    @Test
    fun `PV8 otwieranie i zamykanie panelu`() = runTest {
        val vm = create()
        assertFalse(vm.uiState.value.isAddingRecordings)
        vm.openAddRecordings()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isAddingRecordings)
        vm.closeAddRecordings()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isAddingRecordings)
    }

    @Test
    fun `PV8 openAddRecordings bez canEdit ignorowane`() = runTest {
        val vm = create(SessionState.LoggedIn(BOB))
        vm.openAddRecordings()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isAddingRecordings)
    }

    // --- PV9–PV14: wpisy ---

    @Test
    fun `PV9 onRecordingAdded dokleja wpis`() = runTest {
        val vm = create()
        vm.onRecordingAdded(e4)
        advanceUntilIdle()
        val p = vm.uiState.value.playlist!!
        assertEquals(listOf(e1, e2, e3, e4), p.items)
        assertEquals(4, p.itemCount)
    }

    @Test
    fun `PV9 wpis o obecnym id ignorowany`() = runTest {
        val vm = create()
        vm.onRecordingAdded(e2)
        advanceUntilIdle()
        val p = vm.uiState.value.playlist!!
        assertEquals(listOf(e1, e2, e3), p.items)
        assertEquals(3, p.itemCount)
    }

    @Test
    fun `PV9 bez playlisty ignorowane`() = runTest {
        val gate = repo.getResponses.enqueueGate()
        val vm = create(playlist = null)
        vm.onRecordingAdded(e4)
        advanceUntilIdle()
        assertNull(vm.uiState.value.playlist)

        gate.complete(ApiResult.Success(pl("u1", listOf(e1))))
        advanceUntilIdle()
        assertEquals(listOf(e1), vm.items)
    }

    @Test
    fun `PV10 usuniecie wpisu`() = runTest {
        val vm = create()
        // Wcześniejszy błąd, żeby sprawdzić czyszczenie itemsError.
        repo.removeItemResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.removeItem(e1.id)
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.itemsError)

        val gate = repo.removeItemResponses.enqueueGate()
        vm.removeItem(e2.id)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.isBusy)
        assertNull(s.itemsError)
        assertEquals(listOf(pid to e1.id, pid to e2.id), repo.removeItemCalls)

        gate.complete(ApiResult.Success(Unit))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(listOf(e1, e3), s.playlist!!.items)
        assertEquals(2, s.playlist!!.itemCount)
        assertFalse(s.isBusy)
    }

    @Test
    fun `PV10 itemCount nie spada ponizej zera`() = runTest {
        val vm = create(playlist = pl("u1", listOf(e1), itemCount = 0))
        repo.removeItemResponses.enqueue(ApiResult.Success(Unit))
        vm.removeItem(e1.id)
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.playlist!!.itemCount)
        assertTrue(vm.items.isEmpty())
    }

    @Test
    fun `PV11 404 przy usuwaniu - komunikat i ponowne pobranie`() = runTest {
        val vm = create()
        val f = ApiFailure.Http(404, """{"detail":"Playlist item not found"}""")
        repo.removeItemResponses.enqueue(ApiResult.Failure(f))
        val gate = repo.getResponses.enqueueGate()
        vm.removeItem(e2.id)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(t(f), s.itemsError)
        assertTrue(s.isBusy)
        assertEquals(listOf(pid, pid), repo.getCalls)

        val fresh = pl("u1", listOf(e1, e3))
        // LUKA: PV11 nie mówi (w przeciwieństwie do PO5), czy itemsError zostaje po udanym get — nie sprawdzane.
        gate.complete(ApiResult.Success(fresh))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(fresh, s.playlist)
        assertFalse(s.isBusy)
    }

    @Test
    fun `PV12 inna porazka przy usuwaniu`() = runTest {
        val vm = create()
        val f = ApiFailure.Http(500, null)
        repo.removeItemResponses.enqueue(ApiResult.Failure(f))
        vm.removeItem(e2.id)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.itemsError)
        assertEquals(listOf(e1, e2, e3), s.playlist!!.items)
        assertEquals(3, s.playlist!!.itemCount)
        assertFalse(s.isBusy)
        assertEquals(listOf(pid), repo.getCalls)
    }

    @Test
    fun `PV13 removeItem bez canEdit ignorowane`() = runTest {
        for (session in listOf(SessionState.LoggedIn(BOB), SessionState.LoggedIn(ADMIN), SessionState.Guest)) {
            val vm = create(session)
            vm.removeItem(e2.id)
            advanceUntilIdle()
            assertTrue("$session", repo.removeItemCalls.isEmpty())
            assertEquals(listOf(e1, e2, e3), vm.items)
        }
    }

    @Test
    fun `PV13 removeItem z nieznanym id ignorowane`() = runTest {
        val vm = create()
        vm.removeItem("nieznany")
        advanceUntilIdle()
        assertTrue(repo.removeItemCalls.isEmpty())
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `PV13 removeItem przy isBusy ignorowane`() = runTest {
        val vm = create()
        repo.removeItemResponses.enqueueGate()
        vm.removeItem(e2.id)
        advanceUntilIdle()
        vm.removeItem(e3.id)
        advanceUntilIdle()
        assertEquals(listOf(pid to e2.id), repo.removeItemCalls)
    }

    @Test
    fun `PV14 wpis po usunietym nagraniu usuwany po id wpisu`() = runTest {
        val vm = create(playlist = pl("u1", listOf(e1, E_DELETED, e3)))
        repo.removeItemResponses.enqueue(ApiResult.Success(Unit))
        vm.removeItem(E_DELETED.id)
        advanceUntilIdle()
        assertEquals(listOf(pid to E_DELETED.id), repo.removeItemCalls)
        assertEquals(listOf(e1, e3), vm.items)
    }

    @Test
    fun `PV14 wpis po usunietym nagraniu przesuwany po id wpisu`() = runTest {
        val vm = create(playlist = pl("u1", listOf(e1, E_DELETED, e3)))
        repo.reorderResponses.enqueueGate()
        vm.moveDown(E_DELETED.id)
        advanceUntilIdle()
        assertEquals(listOf(e1, e3, E_DELETED), vm.items)
        assertEquals(listOf(pid to listOf(e1.id, e3.id, E_DELETED.id)), repo.reorderCalls)
    }

    // --- PO1–PO6: kolejność ---

    @Test
    fun `PO1 moveUp - od razu nowa kolejnosc, potem playlista z odpowiedzi`() = runTest {
        val vm = create()
        val gate = repo.reorderResponses.enqueueGate()
        vm.moveUp(e2.id)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(listOf(e2, e1, e3), s.playlist!!.items)
        assertTrue(s.isBusy)
        assertNull(s.itemsError)
        assertEquals(listOf(pid to listOf(e2.id, e1.id, e3.id)), repo.reorderCalls)

        val p = pl("u1", listOf(e2, e1, e3), name = "Z serwera")
        gate.complete(ApiResult.Success(p))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(p, s.playlist)
        assertFalse(s.isBusy)
    }

    @Test
    fun `PO1 moveUp czysci wczesniejszy itemsError`() = runTest {
        val vm = create()
        repo.reorderResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.moveUp(e2.id)
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.itemsError)

        repo.reorderResponses.enqueueGate()
        vm.moveUp(e2.id)
        advanceUntilIdle()
        assertNull(vm.uiState.value.itemsError)
    }

    @Test
    fun `PO2 moveDown`() = runTest {
        val vm = create()
        repo.reorderResponses.enqueueGate()
        vm.moveDown(e2.id)
        advanceUntilIdle()
        assertEquals(listOf(e1, e3, e2), vm.items)
        assertEquals(listOf(pid to listOf(e1.id, e3.id, e2.id)), repo.reorderCalls)
    }

    @Test
    fun `PO3 przesuniecia poza brzeg, nieznane id ignorowane`() = runTest {
        val vm = create()
        vm.moveUp(e1.id)
        vm.moveDown(e3.id)
        vm.moveUp("nieznany")
        vm.moveDown("nieznany")
        advanceUntilIdle()
        assertTrue(repo.reorderCalls.isEmpty())
        assertEquals(listOf(e1, e2, e3), vm.items)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `PO3 bez canEdit ignorowane`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN))
        vm.moveUp(e2.id)
        vm.moveDown(e2.id)
        advanceUntilIdle()
        assertTrue(repo.reorderCalls.isEmpty())
        assertEquals(listOf(e1, e2, e3), vm.items)
    }

    @Test
    fun `PO3 przy isBusy ignorowane`() = runTest {
        val vm = create()
        repo.reorderResponses.enqueueGate()
        vm.moveUp(e2.id)
        advanceUntilIdle()
        vm.moveDown(e1.id)
        vm.moveUp(e3.id)
        advanceUntilIdle()
        assertEquals(1, repo.reorderCalls.size)
        assertEquals(listOf(e2, e1, e3), vm.items)
    }

    @Test
    fun `PO4 porazka reorder przywraca kolejnosc`() = runTest {
        val vm = create()
        val f = ApiFailure.Http(500, null)
        repo.reorderResponses.enqueue(ApiResult.Failure(f))
        vm.moveUp(e2.id)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(listOf(e1, e2, e3), s.playlist!!.items)
        assertEquals(t(f), s.itemsError)
        assertFalse(s.isBusy)
        assertEquals(listOf(pid), repo.getCalls)
    }

    @Test
    fun `PO5 409 przywraca kolejnosc i pobiera playliste od nowa`() = runTest {
        val vm = create()
        val f = ApiFailure.Http(409, """{"detail":"Order must list every playlist item exactly once"}""")
        repo.reorderResponses.enqueue(ApiResult.Failure(f))
        val gate = repo.getResponses.enqueueGate()
        vm.moveUp(e2.id)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(listOf(e1, e2, e3), s.playlist!!.items)
        assertEquals(t(f), s.itemsError)
        assertTrue(s.isBusy)
        assertEquals(listOf(pid, pid), repo.getCalls)

        val fresh = pl("u1", listOf(e3, e1, e2, e4))
        gate.complete(ApiResult.Success(fresh))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(fresh, s.playlist)
        assertEquals(t(f), s.itemsError)
        assertFalse(s.isBusy)
    }

    @Test
    fun `PO5 409, potem porazka get - zostaje przywrocona`() = runTest {
        val vm = create()
        val f = ApiFailure.Http(409, null)
        repo.reorderResponses.enqueue(ApiResult.Failure(f))
        repo.getResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.moveDown(e1.id)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(pl("u1", listOf(e1, e2, e3)), s.playlist)
        assertFalse(s.isBusy)
        assertEquals(listOf(pid, pid), repo.getCalls)
    }

    @Test
    fun `PO6 przesuniecie nie zmienia itemCount`() = runTest {
        val vm = create(playlist = pl("u1", listOf(e1, e2, e3), itemCount = 7))
        repo.reorderResponses.enqueueGate()
        vm.moveUp(e3.id)
        advanceUntilIdle()
        assertEquals(7, vm.uiState.value.playlist!!.itemCount)
    }

    @Test
    fun `PO6 moveUp wpisu po usunietym nagraniu`() = runTest {
        val vm = create(playlist = pl("u1", listOf(e1, E_DELETED, e3)))
        repo.reorderResponses.enqueueGate()
        vm.moveUp(E_DELETED.id)
        advanceUntilIdle()
        assertEquals(listOf(E_DELETED, e1, e3), vm.items)
        assertEquals(listOf(pid to listOf(E_DELETED.id, e1.id, e3.id)), repo.reorderCalls)
        assertEquals(3, vm.uiState.value.playlist!!.itemCount)
    }
}
