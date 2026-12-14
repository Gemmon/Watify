package app.watify.ui.recording

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistPage
import app.watify.data.playlists.PlaylistSummary
import app.watify.data.recordings.Visibility
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakePlaylistsRepository.CreateCall
import app.watify.ui.testing.FakePlaylistsRepository.ListCall
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.rec
import app.watify.ui.testing.summary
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

/** AP1–AP18 i AQ3–AQ5 w docs/mobile-spec.md (`recordingId = "r1"`). */
@OptIn(ExperimentalCoroutinesApi::class)
class AddToPlaylistViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val rid = "r1"
    private val repo = FakePlaylistsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private val listCall = ListCall("u1", 100, 0, rid)

    /** AQ3–AQ5: wywołania `onAdded(playlistId, entry)`. */
    private val added = mutableListOf<Pair<String, PlaylistEntry>>()

    private val pA = summary("pA", itemCount = 2)
    private val pB = summary("pB", itemCount = 5, containsItemId = "i7")
    private val pC = summary("pC", itemCount = 0)

    private fun page(items: List<PlaylistSummary>, total: Int = items.size) =
        ApiResult.Success(PlaylistPage(items, total, 0))

    private fun TestScope.create(session: SessionState = SessionState.LoggedIn(JAN)): AddToPlaylistViewModel {
        account.session.value = session
        val vm = AddToPlaylistViewModel(rid, repo, account, FakeErrorTranslator()) { pid, e -> added += pid to e }
        advanceUntilIdle()
        return vm
    }

    /** Arkusz otwarty, wiersze pA (bez nagrania), pB (z nagraniem, wpis i7), pC. */
    private fun TestScope.opened(): AddToPlaylistViewModel {
        val vm = create()
        repo.listResponses.enqueue(page(listOf(pA, pB, pC)))
        vm.open()
        advanceUntilIdle()
        return vm
    }

    private fun AddToPlaylistViewModel.row(id: String): PlaylistChoice =
        uiState.value.rows.single { it.playlist.id == id }

    private fun TestScope.createAndAdd(vm: AddToPlaylistViewModel, name: String) {
        vm.onNewNameChange(name)
        vm.createAndAdd()
        advanceUntilIdle()
    }

    // --- AP1–AP5: dostępność i lista ---

    @Test
    fun `AP1 utworzenie VM bez wywolan, isAvailable wg sesji`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN))
        assertTrue(vm.uiState.value.isAvailable)
        assertFalse(vm.uiState.value.isOpen)
        assertTrue(repo.calls.isEmpty())

        for (session in listOf(SessionState.Guest, SessionState.Loading)) {
            val other = create(session)
            assertFalse("$session", other.uiState.value.isAvailable)
        }
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `AP1 isAvailable sledzi zmiany sesji`() = runTest {
        val vm = create(SessionState.Loading)
        assertFalse(vm.uiState.value.isAvailable)
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isAvailable)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isAvailable)
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `AP2 open pobiera liste`() = runTest {
        val vm = create()
        val gate = repo.listResponses.enqueueGate()
        vm.open()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.isOpen)
        assertTrue(s.isLoading)
        assertNull(s.error)
        assertNull(s.actionError)
        assertEquals(listOf(listCall), repo.listCalls)

        gate.complete(page(listOf(pA, pB, pC), total = 7))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(listOf(PlaylistChoice(pA), PlaylistChoice(pB), PlaylistChoice(pC)), s.rows)
        assertTrue(s.rows.none { it.isPending })
        assertTrue(s.truncated)
        assertFalse(s.isLoading)
    }

    @Test
    fun `AP2 truncated false gdy pobrano wszystkie`() = runTest {
        val vm = opened()
        assertFalse(vm.uiState.value.truncated)
    }

    @Test
    fun `AP3 open przy gosciu i Loading ignorowane`() = runTest {
        for (session in listOf(SessionState.Guest, SessionState.Loading)) {
            val vm = create(session)
            vm.open()
            advanceUntilIdle()
            assertFalse("$session", vm.uiState.value.isOpen)
        }
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `AP4 porazka listy, potem retry`() = runTest {
        val vm = create()
        val f = ApiFailure.Network
        repo.listResponses.enqueue(ApiResult.Failure(f))
        vm.open()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)

        repo.listResponses.enqueue(page(listOf(pA)))
        vm.retry()
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(listOf(listCall, listCall), repo.listCalls)
        assertNull(s.error)
        assertEquals(listOf(PlaylistChoice(pA)), s.rows)
    }

    @Test
    fun `AP4 retry bez bledu ignorowane`() = runTest {
        val vm = opened()
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf(listCall), repo.listCalls)
    }

    @Test
    fun `AP5 close czysci formularz, open pobiera od nowa`() = runTest {
        val vm = opened()
        createAndAdd(vm, "  ") // newNameError
        repo.addItemResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.toggle("pA") // actionError
        advanceUntilIdle()
        vm.onNewNameChange("Szkic")
        advanceUntilIdle()

        vm.close()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertFalse(s.isOpen)
        assertEquals("", s.newName)
        assertNull(s.newNameError)
        assertNull(s.createError)
        assertNull(s.actionError)

        repo.listResponses.enqueue(page(listOf(pA, pB, pC)))
        vm.open()
        advanceUntilIdle()
        s = vm.uiState.value
        assertTrue(s.isOpen)
        assertEquals(listOf(listCall, listCall), repo.listCalls)
    }

    @Test
    fun `AP5 close czysci createError`() = runTest {
        val vm = opened()
        repo.createResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        createAndAdd(vm, "Nowa")
        assertEquals(t(ApiFailure.Network), vm.uiState.value.createError)
        vm.close()
        advanceUntilIdle()
        assertNull(vm.uiState.value.createError)
    }

    // --- AP6–AP10: zaznaczanie ---

    @Test
    fun `AP6 zaznaczenie dodaje nagranie`() = runTest {
        val vm = opened()
        val gate = repo.addItemResponses.enqueueGate()
        vm.toggle("pA")
        advanceUntilIdle()
        var row = vm.row("pA")
        assertTrue(row.isPending)
        assertTrue(row.checked)
        assertNull(vm.uiState.value.actionError)
        assertEquals(listOf("pA" to rid), repo.addItemCalls)

        gate.complete(ApiResult.Success(PlaylistEntry("i9", rec(rid))))
        advanceUntilIdle()
        row = vm.row("pA")
        assertEquals("i9", row.playlist.containsItemId)
        assertEquals(3, row.playlist.itemCount)
        assertFalse(row.isPending)
        assertTrue(row.checked)
    }

    @Test
    fun `AP6 zaznaczenie czysci wczesniejszy actionError`() = runTest {
        val vm = opened()
        repo.addItemResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.toggle("pA")
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.actionError)

        repo.addItemResponses.enqueueGate()
        vm.toggle("pA")
        advanceUntilIdle()
        assertNull(vm.uiState.value.actionError)
    }

    @Test
    fun `AP7 porazka addItem`() = runTest {
        val vm = opened()
        val f = ApiFailure.Http(409, """{"detail":"Playlist is full"}""")
        repo.addItemResponses.enqueue(ApiResult.Failure(f))
        vm.toggle("pA")
        advanceUntilIdle()
        val row = vm.row("pA")
        assertFalse(row.isPending)
        assertNull(row.playlist.containsItemId)
        assertFalse(row.checked)
        assertEquals(2, row.playlist.itemCount)
        assertEquals(t(f), vm.uiState.value.actionError)
    }

    @Test
    fun `AP8 odznaczenie usuwa wpis`() = runTest {
        val vm = opened()
        val gate = repo.removeItemResponses.enqueueGate()
        vm.toggle("pB")
        advanceUntilIdle()
        var row = vm.row("pB")
        assertTrue(row.isPending)
        assertFalse(row.checked)
        assertEquals(listOf("pB" to "i7"), repo.removeItemCalls)

        gate.complete(ApiResult.Success(Unit))
        advanceUntilIdle()
        row = vm.row("pB")
        assertNull(row.playlist.containsItemId)
        assertEquals(4, row.playlist.itemCount)
        assertFalse(row.isPending)
    }

    @Test
    fun `AP8 404 przy odznaczaniu jak sukces`() = runTest {
        val vm = opened()
        repo.removeItemResponses.enqueue(ApiResult.Failure(ApiFailure.Http(404, """{"detail":"Playlist item not found"}""")))
        vm.toggle("pB")
        advanceUntilIdle()
        val row = vm.row("pB")
        assertNull(row.playlist.containsItemId)
        assertEquals(4, row.playlist.itemCount)
        assertFalse(row.isPending)
        assertNull(vm.uiState.value.actionError)
    }

    @Test
    fun `AP8 itemCount nie spada ponizej zera`() = runTest {
        val vm = create()
        repo.listResponses.enqueue(page(listOf(summary("pZ", itemCount = 0, containsItemId = "i7"))))
        vm.open()
        advanceUntilIdle()
        repo.removeItemResponses.enqueue(ApiResult.Success(Unit))
        vm.toggle("pZ")
        advanceUntilIdle()
        assertEquals(0, vm.row("pZ").playlist.itemCount)
    }

    @Test
    fun `AP9 inna porazka removeItem`() = runTest {
        val vm = opened()
        val f = ApiFailure.Http(500, null)
        repo.removeItemResponses.enqueue(ApiResult.Failure(f))
        vm.toggle("pB")
        advanceUntilIdle()
        val row = vm.row("pB")
        assertFalse(row.isPending)
        assertEquals("i7", row.playlist.containsItemId)
        assertEquals(5, row.playlist.itemCount)
        assertEquals(t(f), vm.uiState.value.actionError)
    }

    @Test
    fun `AP10 toggle wiersza w trakcie zmiany i nieznanego id ignorowane`() = runTest {
        val vm = opened()
        repo.addItemResponses.enqueueGate()
        vm.toggle("pA")
        advanceUntilIdle()
        vm.toggle("pA")
        vm.toggle("nieznany")
        advanceUntilIdle()
        assertEquals(listOf("pA" to rid), repo.addItemCalls)
        assertTrue(repo.removeItemCalls.isEmpty())
        assertTrue(vm.row("pA").isPending)
    }

    @Test
    fun `AP10 inne wiersze zmieniane rownolegle`() = runTest {
        val vm = opened()
        val gateA = repo.addItemResponses.enqueueGate()
        val gateC = repo.addItemResponses.enqueueGate()
        val gateB = repo.removeItemResponses.enqueueGate()
        vm.toggle("pA")
        vm.toggle("pB")
        vm.toggle("pC")
        advanceUntilIdle()
        assertEquals(listOf("pA" to rid, "pC" to rid), repo.addItemCalls)
        assertEquals(listOf("pB" to "i7"), repo.removeItemCalls)
        assertTrue(vm.uiState.value.rows.all { it.isPending })

        gateC.complete(ApiResult.Success(PlaylistEntry("iC", rec(rid))))
        gateB.complete(ApiResult.Success(Unit))
        gateA.complete(ApiResult.Success(PlaylistEntry("iA", rec(rid))))
        advanceUntilIdle()
        assertEquals("iA", vm.row("pA").playlist.containsItemId)
        assertNull(vm.row("pB").playlist.containsItemId)
        assertEquals("iC", vm.row("pC").playlist.containsItemId)
        assertTrue(vm.uiState.value.rows.none { it.isPending })
    }

    // --- AP11–AP16: nowa playlista ---

    @Test
    fun `AP11 onNewNameChange czysci bledy`() = runTest {
        val vm = opened()
        createAndAdd(vm, "  ")
        assertEquals("Podaj nazwę playlisty", vm.uiState.value.newNameError)
        repo.createResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        createAndAdd(vm, "Nowa")
        assertEquals(t(ApiFailure.Network), vm.uiState.value.createError)
        createAndAdd(vm, "  ") // ponownie błąd pola

        vm.onNewNameChange("x")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("x", s.newName)
        assertNull(s.newNameError)
        assertNull(s.createError)
    }

    @Test
    fun `AP12 nieprawidlowa nazwa nowej playlisty`() = runTest {
        val vm = opened()
        createAndAdd(vm, "  ")
        assertEquals("Podaj nazwę playlisty", vm.uiState.value.newNameError)
        createAndAdd(vm, "x".repeat(101))
        assertEquals("Nazwa może mieć najwyżej 100 znaków", vm.uiState.value.newNameError)
        assertTrue(repo.createCalls.isEmpty())
        assertFalse(vm.uiState.value.isCreating)
    }

    @Test
    fun `AP13 utworzenie i dodanie`() = runTest {
        val vm = opened()
        val createGate = repo.createResponses.enqueueGate()
        val addGate = repo.addItemResponses.enqueueGate()
        createAndAdd(vm, "  Bieganie ")
        assertTrue(vm.uiState.value.isCreating)
        assertEquals(listOf(CreateCall("Bieganie", null, Visibility.Public)), repo.createCalls)

        val s = summary("p9", name = "Bieganie", itemCount = 0)
        createGate.complete(ApiResult.Success(s))
        advanceUntilIdle()
        assertEquals(listOf("p9" to rid), repo.addItemCalls)

        addGate.complete(ApiResult.Success(PlaylistEntry("i9", rec(rid))))
        advanceUntilIdle()
        val st = vm.uiState.value
        val first = st.rows.first()
        assertEquals("p9", first.playlist.id)
        assertEquals("i9", first.playlist.containsItemId)
        assertEquals(1, first.playlist.itemCount)
        assertFalse(first.isPending) // LUKA: stan isPending nowego wiersza nieokreślony — przyjęto false
        assertTrue(first.checked)
        assertEquals(listOf("p9", "pA", "pB", "pC"), st.rows.map { it.playlist.id })
        assertEquals("", st.newName)
        assertFalse(st.isCreating)
    }

    @Test
    fun `AP14 porazka create`() = runTest {
        val vm = opened()
        val f = ApiFailure.Http(500, null)
        repo.createResponses.enqueue(ApiResult.Failure(f))
        createAndAdd(vm, "  Bieganie ")
        val s = vm.uiState.value
        assertEquals(t(f), s.createError)
        assertFalse(s.isCreating)
        assertEquals("  Bieganie ", s.newName)
        assertTrue(repo.addItemCalls.isEmpty())
        assertEquals(listOf("pA", "pB", "pC"), s.rows.map { it.playlist.id })
    }

    @Test
    fun `AP15 create ok, addItem porazka`() = runTest {
        val vm = opened()
        repo.createResponses.enqueue(ApiResult.Success(summary("p9", name = "Bieganie")))
        val g = ApiFailure.Network
        repo.addItemResponses.enqueue(ApiResult.Failure(g))
        createAndAdd(vm, "Bieganie")
        val s = vm.uiState.value
        val first = s.rows.first()
        assertEquals("p9", first.playlist.id)
        assertNull(first.playlist.containsItemId)
        assertFalse(first.isPending)
        assertEquals("Utworzono playlistę, ale nie dodano nagrania: " + t(g), s.actionError)
        assertEquals("", s.newName)
        assertFalse(s.isCreating)
    }

    @Test
    fun `AP16 createAndAdd w trakcie tworzenia ignorowane`() = runTest {
        val vm = opened()
        repo.createResponses.enqueueGate()
        createAndAdd(vm, "Bieganie")
        vm.createAndAdd()
        advanceUntilIdle()
        assertEquals(1, repo.createCalls.size)
    }

    // LUKA: nie określono, czy createAndAdd() wymaga otwartego arkusza — testy otwierają go zawsze.
    @Test
    fun `AP16 createAndAdd bez dostepnosci ignorowane`() = runTest {
        val vm = create(SessionState.Guest)
        createAndAdd(vm, "Bieganie")
        assertTrue(repo.calls.isEmpty())
        assertFalse(vm.uiState.value.isCreating)
    }

    // --- AP17–AP18 ---

    @Test
    fun `AP17 utrata sesji zamyka arkusz`() = runTest {
        val vm = opened()
        assertTrue(vm.uiState.value.isOpen)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isAvailable)
        assertFalse(vm.uiState.value.isOpen)
    }

    @Test
    fun `AP17 przejscie w Loading zamyka arkusz`() = runTest {
        val vm = opened()
        account.session.value = SessionState.Loading
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isAvailable)
        assertFalse(vm.uiState.value.isOpen)
    }

    @Test
    fun `AP18 PlaylistChoice checked`() {
        val without = summary("p", containsItemId = null)
        val with = summary("p", containsItemId = "i1")
        assertFalse(PlaylistChoice(without, isPending = false).checked)
        assertTrue(PlaylistChoice(with, isPending = false).checked)
        assertTrue(PlaylistChoice(without, isPending = true).checked)
        assertFalse(PlaylistChoice(with, isPending = true).checked)
    }

    // --- AQ3–AQ5: onAdded (kolejka z playlisty dostaje nowy wpis) ---

    @Test
    fun `AQ3 dodanie przez toggle wola onAdded dokladnie raz`() = runTest {
        val vm = opened()
        val e = PlaylistEntry("i9", rec(rid))
        val gate = repo.addItemResponses.enqueueGate()
        vm.toggle("pA")
        advanceUntilIdle()
        assertTrue("onAdded przed odpowiedzią", added.isEmpty())
        gate.complete(ApiResult.Success(e))
        advanceUntilIdle()
        assertEquals(listOf("pA" to e), added)
    }

    @Test
    fun `AQ4 odznaczenie nie wola onAdded`() = runTest {
        val vm = opened()
        repo.removeItemResponses.enqueue(ApiResult.Success(Unit))
        vm.toggle("pB")
        advanceUntilIdle()
        assertTrue(added.isEmpty())
    }

    @Test
    fun `AQ4 porazka addItem nie wola onAdded`() = runTest {
        val vm = opened()
        repo.addItemResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.toggle("pA")
        advanceUntilIdle()
        assertTrue(added.isEmpty())
    }

    @Test
    fun `AQ5 createAndAdd wola onAdded z id nowej playlisty`() = runTest {
        val vm = opened()
        val e = PlaylistEntry("i9", rec(rid))
        repo.createResponses.enqueue(ApiResult.Success(summary("p9", name = "Bieganie")))
        repo.addItemResponses.enqueue(ApiResult.Success(e))
        createAndAdd(vm, "Bieganie")
        assertEquals(listOf("p9" to e), added)
    }

    @Test
    fun `AQ5 porazka create albo addItem po create nie wola onAdded`() = runTest {
        val vm = opened()
        repo.createResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        createAndAdd(vm, "Bieganie")
        repo.createResponses.enqueue(ApiResult.Success(summary("p9", name = "Bieganie")))
        repo.addItemResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        createAndAdd(vm, "Bieganie")
        assertTrue(added.isEmpty())
    }
}
