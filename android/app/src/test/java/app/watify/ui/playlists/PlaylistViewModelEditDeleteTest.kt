package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.playlists.Playlist
import app.watify.data.recordings.Visibility
import app.watify.ui.testing.ADMIN
import app.watify.ui.testing.BOB
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakePlaylistsRepository.UpdateCall
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.entry
import app.watify.ui.testing.pl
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

/** PE1–PE9 i PD1–PD7 w docs/mobile-spec.md; `pl` z nazwą „Bieganie”, opisem „opis”, Public. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistViewModelEditDeleteTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val pid = "p1"
    private val repo = FakePlaylistsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private val items = listOf(entry(1), entry(2), entry(3))
    private val base = pl("u1", items)

    private val emptyName = "Podaj nazwę playlisty"
    private val longName = "Nazwa może mieć najwyżej 100 znaków"
    private val longDescription = "Opis może mieć najwyżej 500 znaków"

    private fun TestScope.create(
        session: SessionState = SessionState.LoggedIn(JAN),
        playlist: Playlist = base,
    ): PlaylistViewModel {
        account.session.value = session
        repo.getResponses.enqueue(ApiResult.Success(playlist))
        val vm = PlaylistViewModel(pid, repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.editing(playlist: Playlist = base): PlaylistViewModel {
        val vm = create(playlist = playlist)
        vm.startEdit()
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.save(vm: PlaylistViewModel) {
        vm.save()
        advanceUntilIdle()
    }

    // --- PE ---

    @Test
    fun `PE1 startEdit wypelnia szkice`() = runTest {
        val vm = editing()
        val s = vm.uiState.value
        assertTrue(s.isEditing)
        assertEquals("Bieganie", s.nameDraft)
        assertEquals("opis", s.descriptionDraft)
        assertEquals(Visibility.Public, s.visibilityDraft)
        assertNull(s.nameError)
        assertNull(s.descriptionError)
        assertNull(s.saveError)
    }

    @Test
    fun `PE1 brak opisu daje pusty szkic, widocznosc z playlisty`() = runTest {
        val vm = editing(pl("u1", items, description = null, visibility = Visibility.Unlisted))
        val s = vm.uiState.value
        assertEquals("", s.descriptionDraft)
        assertEquals(Visibility.Unlisted, s.visibilityDraft)
    }

    @Test
    fun `PE1 startEdit czysci bledy poprzedniej edycji`() = runTest {
        val vm = editing()
        vm.onNameChange("  ")
        vm.onDescriptionChange("x".repeat(501))
        save(vm)
        vm.cancelEdit()
        vm.startEdit()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.isEditing)
        assertEquals("Bieganie", s.nameDraft)
        assertNull(s.nameError)
        assertNull(s.descriptionError)
        assertNull(s.saveError)
    }

    @Test
    fun `PE1 bez canEdit ignorowane`() = runTest {
        for (session in listOf(SessionState.LoggedIn(BOB), SessionState.LoggedIn(ADMIN), SessionState.Guest)) {
            val vm = create(session)
            vm.startEdit()
            advanceUntilIdle()
            assertFalse("$session", vm.uiState.value.isEditing)
        }
    }

    @Test
    fun `PE1 przy isEditing ignorowane`() = runTest {
        val vm = editing()
        vm.onNameChange("Zmieniona")
        vm.startEdit()
        advanceUntilIdle()
        assertEquals("Zmieniona", vm.uiState.value.nameDraft)
    }

    @Test
    fun `PE2 cancelEdit`() = runTest {
        val vm = editing()
        vm.onNameChange("  ")
        save(vm)
        assertEquals(emptyName, vm.uiState.value.nameError)

        vm.cancelEdit()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.isEditing)
        assertNull(s.nameError)
        assertNull(s.descriptionError)
        assertNull(s.saveError)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `PE3 zmiany szkicu czyszcza bledy`() = runTest {
        val vm = editing()
        vm.onNameChange("  ")
        vm.onDescriptionChange("x".repeat(501))
        save(vm)

        vm.onNameChange("Nowa")
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals("Nowa", s.nameDraft)
        assertNull(s.nameError)
        assertEquals(longDescription, s.descriptionError) // LUKA: drugi błąd pola zostaje (jak NP3)

        vm.onDescriptionChange("krótki")
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals("krótki", s.descriptionDraft)
        assertNull(s.descriptionError)

        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertEquals(Visibility.Unlisted, vm.uiState.value.visibilityDraft)
    }

    @Test
    fun `PE3 zmiany szkicu czyszcza saveError`() = runTest {
        val vm = editing()
        repeat(3) { repo.updateResponses.enqueue(ApiResult.Failure(ApiFailure.Network)) }

        vm.onNameChange("A1")
        save(vm)
        assertEquals(t(ApiFailure.Network), vm.uiState.value.saveError)
        vm.onNameChange("A2")
        advanceUntilIdle()
        assertNull(vm.uiState.value.saveError)

        save(vm)
        vm.onDescriptionChange("inny")
        advanceUntilIdle()
        assertNull(vm.uiState.value.saveError)

        save(vm)
        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertNull(vm.uiState.value.saveError)
    }

    @Test
    fun `PE4 pusta nazwa i za dlugi opis - oba bledy naraz`() = runTest {
        val vm = editing()
        vm.onNameChange("  ")
        vm.onDescriptionChange("x".repeat(501))
        save(vm)
        val s = vm.uiState.value
        assertEquals(emptyName, s.nameError)
        assertEquals(longDescription, s.descriptionError)
        assertTrue(s.isEditing)
        assertFalse(s.isSaving)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `PE4 za dluga nazwa`() = runTest {
        val vm = editing()
        vm.onNameChange("x".repeat(101))
        save(vm)
        assertEquals(longName, vm.uiState.value.nameError)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `PE5 zapis bez zmian zamyka edycje bez wywolania`() = runTest {
        val vm = editing()
        vm.onNameChange("  Bieganie ")
        vm.onDescriptionChange(" opis ")
        save(vm)
        assertFalse(vm.uiState.value.isEditing)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `PE5 brak opisu i pusty szkic opisu to brak zmian`() = runTest {
        val vm = editing(pl("u1", items, description = null))
        vm.onDescriptionChange("   ")
        save(vm)
        assertFalse(vm.uiState.value.isEditing)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `PE6 zmiana nazwy`() = runTest {
        val vm = editing()
        vm.onNameChange("  Nowa ")
        val gate = repo.updateResponses.enqueueGate()
        save(vm)
        assertTrue(vm.uiState.value.isSaving)
        assertEquals(listOf(UpdateCall(pid, "Nowa", null, null)), repo.updateCalls)

        gate.complete(
            ApiResult.Success(
                summary(pid, name = "Nowa", description = "z serwera", visibility = Visibility.Unlisted, itemCount = 99),
            ),
        )
        advanceUntilIdle()
        val s = vm.uiState.value
        val p = s.playlist!!
        assertEquals("Nowa", p.name)
        assertEquals("z serwera", p.description)
        assertEquals(Visibility.Unlisted, p.visibility)
        assertEquals(items, p.items)
        assertEquals(3, p.itemCount)
        assertFalse(s.isEditing)
        assertFalse(s.isSaving)
    }

    @Test
    fun `PE7 opis usuniety`() = runTest {
        val vm = editing()
        vm.onDescriptionChange("  ")
        repo.updateResponses.enqueueGate()
        save(vm)
        assertEquals(listOf(UpdateCall(pid, null, "", null)), repo.updateCalls)
    }

    @Test
    fun `PE7 opis zmieniony`() = runTest {
        val vm = editing()
        vm.onDescriptionChange(" inny ")
        repo.updateResponses.enqueueGate()
        save(vm)
        assertEquals(listOf(UpdateCall(pid, null, "inny", null)), repo.updateCalls)
    }

    @Test
    fun `PE7 tylko widocznosc`() = runTest {
        val vm = editing()
        vm.onVisibilityChange(Visibility.Unlisted)
        repo.updateResponses.enqueueGate()
        save(vm)
        assertEquals(listOf(UpdateCall(pid, null, null, Visibility.Unlisted)), repo.updateCalls)
    }

    @Test
    fun `PE8 porazka update`() = runTest {
        val vm = editing()
        vm.onNameChange("Nowa")
        vm.onDescriptionChange("inny")
        val f = ApiFailure.Http(403, """{"detail":"You can only edit your own playlists"}""")
        repo.updateResponses.enqueue(ApiResult.Failure(f))
        save(vm)
        val s = vm.uiState.value
        assertEquals(t(f), s.saveError)
        assertFalse(s.isSaving)
        assertTrue(s.isEditing)
        assertEquals("Nowa", s.nameDraft)
        assertEquals("inny", s.descriptionDraft)
        assertEquals("Bieganie", s.playlist!!.name)
    }

    @Test
    fun `PE9 save w trakcie zapisu ignorowane`() = runTest {
        val vm = editing()
        vm.onNameChange("Nowa")
        repo.updateResponses.enqueueGate()
        save(vm)
        save(vm)
        assertEquals(1, repo.updateCalls.size)
    }

    @Test
    fun `PE9 save bez isEditing ignorowane`() = runTest {
        val vm = create()
        save(vm)
        assertTrue(repo.updateCalls.isEmpty())
        assertFalse(vm.uiState.value.isEditing)
        assertFalse(vm.uiState.value.isSaving)
    }

    // --- PD ---

    @Test
    fun `PD1 requestDelete przy canDelete`() = runTest {
        val vm = create()
        vm.requestDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.confirmDelete)
        assertNull(vm.uiState.value.deleteError)
    }

    @Test
    fun `PD1 requestDelete czysci deleteError`() = runTest {
        val vm = create()
        repo.deleteResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.requestDelete()
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.deleteError)

        vm.requestDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.confirmDelete)
        assertNull(vm.uiState.value.deleteError)
    }

    @Test
    fun `PD1 requestDelete bez canDelete ignorowane`() = runTest {
        for (session in listOf(SessionState.LoggedIn(BOB), SessionState.Guest)) {
            val vm = create(session)
            vm.requestDelete()
            advanceUntilIdle()
            assertFalse("$session", vm.uiState.value.confirmDelete)
        }
    }

    @Test
    fun `PD2 cancelDelete`() = runTest {
        val vm = create()
        vm.requestDelete()
        vm.cancelDelete()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.confirmDelete)
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `PD3 usuniecie przez wlasciciela`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        vm.requestDelete()
        advanceUntilIdle()
        val gate = repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertFalse(s.confirmDelete)
        assertTrue(s.isDeleting)
        assertEquals(listOf(pid), repo.deleteCalls)
        assertTrue(effects.isEmpty())

        gate.complete(ApiResult.Success(Unit))
        advanceUntilIdle()
        assertEquals(listOf<PlaylistEffect>(PlaylistEffect.Deleted("Bieganie", byOwner = true)), effects)
        s = vm.uiState.value
        assertTrue(s.isDeleting)
    }

    @Test
    fun `PD4 administrator usuwa cudza playliste`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN), pl("u1", items))
        val effects = collectAll(vm.effects)
        repo.deleteResponses.enqueue(ApiResult.Success(Unit))
        vm.requestDelete()
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf<PlaylistEffect>(PlaylistEffect.Deleted("Bieganie", byOwner = false)), effects)
    }

    @Test
    fun `PD4 administrator usuwa wlasna playliste`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN), pl("u9", items))
        val effects = collectAll(vm.effects)
        repo.deleteResponses.enqueue(ApiResult.Success(Unit))
        vm.requestDelete()
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf<PlaylistEffect>(PlaylistEffect.Deleted("Bieganie", byOwner = true)), effects)
    }

    @Test
    fun `PD5 404 przy usuwaniu jak sukces`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        repo.deleteResponses.enqueue(ApiResult.Failure(ApiFailure.Http(404, """{"detail":"Playlist not found"}""")))
        vm.requestDelete()
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf<PlaylistEffect>(PlaylistEffect.Deleted("Bieganie", byOwner = true)), effects)
        assertTrue(vm.uiState.value.isDeleting)
        assertNull(vm.uiState.value.deleteError)
    }

    @Test
    fun `PD6 inna porazka przy usuwaniu`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        val f = ApiFailure.Http(500, null)
        repo.deleteResponses.enqueue(ApiResult.Failure(f))
        vm.requestDelete()
        vm.confirmDelete()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.deleteError)
        assertFalse(s.isDeleting)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `PD7 confirmDelete bez potwierdzenia ignorowane`() = runTest {
        val vm = create()
        vm.confirmDelete()
        advanceUntilIdle()
        assertTrue(repo.deleteCalls.isEmpty())
        assertFalse(vm.uiState.value.isDeleting)
    }

    @Test
    fun `PD7 confirmDelete i requestDelete w trakcie usuwania ignorowane`() = runTest {
        val vm = create()
        repo.deleteResponses.enqueueGate()
        vm.requestDelete()
        vm.confirmDelete()
        advanceUntilIdle()

        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf(pid), repo.deleteCalls)

        vm.requestDelete()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.confirmDelete)
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf(pid), repo.deleteCalls)
        assertTrue(vm.uiState.value.isDeleting)
    }
}
