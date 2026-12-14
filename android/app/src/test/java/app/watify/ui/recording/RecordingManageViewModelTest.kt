package app.watify.ui.recording

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import app.watify.ui.testing.ADMIN
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeRecordingsRepository
import app.watify.ui.testing.FakeRecordingsRepository.UpdateCall
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.rec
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

/** ED1–ED14, DL1–DL9 w docs/mobile-spec.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordingManageViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val rid = "rec-1"
    private val repo = FakeRecordingsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private val emptyTitle = "Podaj tytuł"
    private val longTitle = "Tytuł może mieć najwyżej 200 znaków"

    /** `r(owner)` ze specyfikacji. */
    private fun r(owner: String, visibility: Visibility = Visibility.Public): Recording =
        rec(rid, title = "Demo", ownerId = owner, visibility = visibility)

    private fun TestScope.create(
        session: SessionState = SessionState.LoggedIn(JAN),
        recording: Recording? = r("u1"),
    ): RecordingManageViewModel {
        account.session.value = session
        val vm = RecordingManageViewModel(rid, repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        if (recording != null) {
            vm.onRecording(recording)
            advanceUntilIdle()
        }
        return vm
    }

    /** Właściciel JAN w trybie edycji `r("u1")`. */
    private fun TestScope.editing(): RecordingManageViewModel {
        val vm = create()
        vm.startEdit()
        advanceUntilIdle()
        return vm
    }

    // --- ED1–ED5: uprawnienia ---

    @Test
    fun `ED1 wlasciciel moze edytowac i usuwac`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN), r("u1"))
        val s = vm.uiState.value
        assertEquals(r("u1"), s.recording)
        assertTrue(s.canEdit)
        assertTrue(s.canDelete)
        assertFalse(s.isEditing)
    }

    @Test
    fun `ED2 inny uzytkownik bez uprawnien`() = runTest {
        val s = create(SessionState.LoggedIn(JAN), r("u2")).uiState.value
        assertFalse(s.canEdit)
        assertFalse(s.canDelete)
    }

    @Test
    fun `ED3 administrator moze tylko usuwac cudze`() = runTest {
        val s = create(SessionState.LoggedIn(ADMIN), r("u2")).uiState.value
        assertFalse(s.canEdit)
        assertTrue(s.canDelete)
    }

    @Test
    fun `ED4 gosc i Loading bez uprawnien`() = runTest {
        for (session in listOf(SessionState.Guest, SessionState.Loading)) {
            val vm = RecordingManageViewModel(rid, repo, FakeAccountRepository(session), FakeErrorTranslator())
            vm.onRecording(r("u1"))
            advanceUntilIdle()
            val s = vm.uiState.value
            assertFalse("$session", s.canEdit)
            assertFalse("$session", s.canDelete)
        }
    }

    @Test
    fun `ED5 wylogowanie w trakcie edycji zamyka edycje`() = runTest {
        val vm = editing()
        assertTrue(vm.uiState.value.isEditing)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.canEdit)
        assertFalse(s.canDelete)
        assertFalse(s.isEditing)
    }

    @Test
    fun `ED5 wylogowanie przy potwierdzeniu usuwania zamyka okno`() = runTest {
        val vm = create()
        vm.requestDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.confirmDelete)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.canDelete)
        assertFalse(s.confirmDelete)
    }

    @Test
    fun `ED5 utrata roli administratora zamyka potwierdzenie usuwania cudzego`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN), r("u2"))
        vm.requestDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.confirmDelete)
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.canDelete)
        assertFalse(vm.uiState.value.confirmDelete)
    }

    @Test
    fun `ED5 zmiana sesji na administratora zamyka edycje, usuwanie zostaje`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN), r("u1"))
        vm.startEdit()
        vm.requestDelete()
        advanceUntilIdle()
        account.session.value = SessionState.LoggedIn(ADMIN)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.canEdit)
        assertTrue(s.canDelete)
        assertFalse(s.isEditing)
        assertTrue(s.confirmDelete)
    }

    @Test
    fun `ED5 zmiana sesji bez utraty uprawnien nie zamyka edycji`() = runTest {
        val vm = editing()
        vm.onTitleChange("Nowy")
        vm.requestDelete()
        advanceUntilIdle()
        account.session.value = SessionState.LoggedIn(JAN.copy(displayName = "Jan Nowak"))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.canEdit)
        assertTrue(s.isEditing)
        assertTrue(s.confirmDelete)
        assertEquals("Nowy", s.titleDraft)
    }

    // --- ED6–ED8: formularz ---

    @Test
    fun `ED6 startEdit wypelnia szkice z nagrania`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN), r("u1", Visibility.Unlisted))
        vm.startEdit()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.isEditing)
        assertEquals("Demo", s.titleDraft)
        assertEquals(Visibility.Unlisted, s.visibilityDraft)
        assertNull(s.titleError)
        assertNull(s.saveError)
    }

    @Test
    fun `ED6 startEdit po anulowaniu zaczyna od danych nagrania`() = runTest {
        val vm = editing()
        vm.onTitleChange("Inny")
        vm.onVisibilityChange(Visibility.Unlisted)
        vm.cancelEdit()
        vm.startEdit()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("Demo", s.titleDraft)
        assertEquals(Visibility.Public, s.visibilityDraft)
    }

    @Test
    fun `ED6 startEdit bez canEdit ignorowane`() = runTest {
        for (session in listOf(SessionState.LoggedIn(JAN), SessionState.LoggedIn(ADMIN))) {
            val vm = RecordingManageViewModel(rid, repo, FakeAccountRepository(session), FakeErrorTranslator())
            vm.onRecording(r("u2"))
            vm.startEdit()
            advanceUntilIdle()
            assertFalse("$session", vm.uiState.value.isEditing)
        }
    }

    @Test
    fun `ED7 cancelEdit zamyka formularz i czysci bledy`() = runTest {
        val vm = editing()
        vm.onTitleChange("   ")
        vm.save()
        advanceUntilIdle()
        assertEquals(emptyTitle, vm.uiState.value.titleError)
        vm.cancelEdit()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.isEditing)
        assertNull(s.titleError)
        assertNull(s.saveError)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `ED7 cancelEdit czysci blad zapisu`() = runTest {
        val vm = editing()
        vm.onTitleChange("Nowy")
        repo.updateResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.save()
        advanceUntilIdle()
        vm.cancelEdit()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isEditing)
        assertNull(vm.uiState.value.saveError)
        assertEquals(1, repo.updateCalls.size)
    }

    @Test
    fun `ED8 onTitleChange zmienia szkic i czysci bledy`() = runTest {
        val vm = editing()
        vm.onTitleChange("   ")
        vm.save()
        advanceUntilIdle()
        vm.onTitleChange("x")
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals("x", s.titleDraft)
        assertNull(s.titleError)

        repo.updateResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.save()
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.saveError)
        vm.onTitleChange("xy")
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals("xy", s.titleDraft)
        assertNull(s.saveError)
        assertNull(s.titleError)
    }

    @Test
    fun `ED8 onVisibilityChange zmienia szkic i czysci bledy`() = runTest {
        val vm = editing()
        vm.onTitleChange("   ")
        vm.save()
        advanceUntilIdle()
        assertEquals(emptyTitle, vm.uiState.value.titleError)
        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(Visibility.Unlisted, s.visibilityDraft)
        assertNull(s.titleError)

        vm.onTitleChange("Nowy")
        repo.updateResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.save()
        advanceUntilIdle()
        vm.onVisibilityChange(Visibility.Public)
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(Visibility.Public, s.visibilityDraft)
        assertNull(s.saveError)
    }

    // --- ED9–ED14: zapis ---

    @Test
    fun `ED9 pusty tytul`() = runTest {
        val vm = editing()
        vm.onTitleChange("   ")
        vm.save()
        advanceUntilIdle()
        assertEquals(emptyTitle, vm.uiState.value.titleError)
        assertTrue(vm.uiState.value.isEditing)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `ED9 tytul 201 znakow`() = runTest {
        val vm = editing()
        vm.onTitleChange("a".repeat(201))
        vm.save()
        advanceUntilIdle()
        assertEquals(longTitle, vm.uiState.value.titleError)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `ED10 zapis bez zmian zamyka formularz bez wywolania`() = runTest {
        val vm = editing()
        vm.onTitleChange("  Demo  ")
        vm.save()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isEditing)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `ED10 zmiana widocznosci tam i z powrotem to brak zmian`() = runTest {
        val vm = editing()
        vm.onVisibilityChange(Visibility.Unlisted)
        vm.onVisibilityChange(Visibility.Public)
        vm.save()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isEditing)
        assertTrue(repo.updateCalls.isEmpty())
    }

    @Test
    fun `ED11 zapis wysyla oba pola i aktualizuje nagranie`() = runTest {
        val vm = editing()
        val effects = collectAll(vm.effects)
        vm.onTitleChange("  Nowy  ")
        vm.onVisibilityChange(Visibility.Unlisted)
        val gate = repo.updateResponses.enqueueGate()
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSaving)
        assertEquals(listOf(UpdateCall(rid, "Nowy", Visibility.Unlisted)), repo.updateCalls)
        assertTrue(effects.isEmpty())

        val n = r("u1", Visibility.Unlisted).copy(title = "Nowy")
        gate.complete(ApiResult.Success(n))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(n, s.recording)
        assertFalse(s.isEditing)
        assertFalse(s.isSaving)
        assertEquals(listOf(RecordingManageEffect.Updated(n)), effects)
    }

    @Test
    fun `ED11 sama zmiana widocznosci wysyla tez tytul`() = runTest {
        val vm = editing()
        vm.onVisibilityChange(Visibility.Unlisted)
        repo.updateResponses.enqueueGate()
        vm.save()
        advanceUntilIdle()
        assertEquals(listOf(UpdateCall(rid, "Demo", Visibility.Unlisted)), repo.updateCalls)
    }

    @Test
    fun `ED11 sama zmiana tytulu wysyla tez widocznosc`() = runTest {
        val vm = editing()
        vm.onTitleChange("Nowy")
        repo.updateResponses.enqueueGate()
        vm.save()
        advanceUntilIdle()
        assertEquals(listOf(UpdateCall(rid, "Nowy", Visibility.Public)), repo.updateCalls)
    }

    @Test
    fun `ED12 blad zapisu zostawia formularz`() = runTest {
        val vm = editing()
        val effects = collectAll(vm.effects)
        vm.onTitleChange("Nowy")
        vm.onVisibilityChange(Visibility.Unlisted)
        val f = ApiFailure.Http(403, """{"detail":"You can only edit your own recordings"}""")
        repo.updateResponses.enqueue(ApiResult.Failure(f))
        vm.save()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.saveError)
        assertFalse(s.isSaving)
        assertTrue(s.isEditing)
        assertEquals("Nowy", s.titleDraft)
        assertEquals(Visibility.Unlisted, s.visibilityDraft)
        assertEquals(r("u1"), s.recording)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `ED13 save w trakcie zapisu ignorowane`() = runTest {
        val vm = editing()
        vm.onTitleChange("Nowy")
        repo.updateResponses.enqueueGate()
        vm.save()
        vm.save()
        advanceUntilIdle()
        assertEquals(1, repo.updateCalls.size)
    }

    @Test
    fun `ED13 save bez edycji ignorowane`() = runTest {
        val vm = create()
        vm.save()
        advanceUntilIdle()
        assertTrue(repo.updateCalls.isEmpty())
        assertFalse(vm.uiState.value.isEditing)
        assertNull(vm.uiState.value.titleError)
    }

    @Test
    fun `ED14 nowe dane w trakcie edycji nie ruszaja szkicow`() = runTest {
        val vm = editing()
        vm.onTitleChange("Mój szkic")
        vm.onVisibilityChange(Visibility.Unlisted)
        val fresh = r("u1").copy(title = "Zmieniony gdzie indziej", likeCount = 5)
        vm.onRecording(fresh)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(fresh, s.recording)
        assertTrue(s.isEditing)
        assertEquals("Mój szkic", s.titleDraft)
        assertEquals(Visibility.Unlisted, s.visibilityDraft)
        assertTrue(s.canEdit)
        assertTrue(s.canDelete)
    }

    @Test
    fun `ED14 nowe dane przeliczaja uprawnienia`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN), r("u2"))
        assertFalse(vm.uiState.value.canEdit)
        vm.onRecording(r("u1"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canEdit)
        assertTrue(vm.uiState.value.canDelete)
        assertEquals(r("u1"), vm.uiState.value.recording)
    }

    // --- DL ---

    @Test
    fun `DL1 requestDelete otwiera potwierdzenie`() = runTest {
        val vm = create()
        vm.requestDelete()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertTrue(s.confirmDelete)
        assertNull(s.deleteError)
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `DL1 requestDelete czysci poprzedni blad usuwania`() = runTest {
        val vm = create()
        vm.requestDelete()
        repo.deleteResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.deleteError)
        vm.requestDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.confirmDelete)
        assertNull(vm.uiState.value.deleteError)
        assertEquals(1, repo.deleteCalls.size)
    }

    @Test
    fun `DL2 requestDelete bez canDelete ignorowane`() = runTest {
        val cases = listOf(
            SessionState.LoggedIn(JAN) to r("u2"),
            SessionState.Guest to r("u1"),
            SessionState.Loading to r("u1"),
        )
        for ((session, recording) in cases) {
            val vm = RecordingManageViewModel(rid, repo, FakeAccountRepository(session), FakeErrorTranslator())
            vm.onRecording(recording)
            vm.requestDelete()
            advanceUntilIdle()
            assertFalse("$session", vm.uiState.value.confirmDelete)
        }
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `DL3 cancelDelete zamyka potwierdzenie`() = runTest {
        val vm = create()
        vm.requestDelete()
        vm.cancelDelete()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.confirmDelete)
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `DL4 wlasciciel usuwa nagranie`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN), r("u1"))
        val effects = collectAll(vm.effects)
        vm.requestDelete()
        val gate = repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertFalse(s.confirmDelete)
        assertTrue(s.isDeleting)
        assertEquals(listOf(rid), repo.deleteCalls)
        assertTrue(effects.isEmpty())

        gate.complete(ApiResult.Success(Unit))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(listOf(RecordingManageEffect.Deleted("Demo", "u1", byOwner = true)), effects)
        assertTrue(s.isDeleting)
        assertNull(s.deleteError)
    }

    @Test
    fun `DL5 administrator usuwa cudze nagranie`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN), r("u2"))
        val effects = collectAll(vm.effects)
        vm.requestDelete()
        val gate = repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.confirmDelete)
        assertTrue(vm.uiState.value.isDeleting)
        assertEquals(listOf(rid), repo.deleteCalls)

        gate.complete(ApiResult.Success(Unit))
        advanceUntilIdle()
        assertEquals(listOf(RecordingManageEffect.Deleted("Demo", "u2", byOwner = false)), effects)
        assertTrue(vm.uiState.value.isDeleting)
    }

    @Test
    fun `DL6 404 przy usuwaniu jak sukces`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        vm.requestDelete()
        repo.deleteResponses.enqueue(
            ApiResult.Failure(ApiFailure.Http(404, """{"detail":"Recording not found"}""")),
        )
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf(RecordingManageEffect.Deleted("Demo", "u1", byOwner = true)), effects)
        assertTrue(vm.uiState.value.isDeleting)
        assertNull(vm.uiState.value.deleteError)
    }

    @Test
    fun `DL7 inna porazka usuwania`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        vm.requestDelete()
        val f = ApiFailure.Http(403, """{"detail":"You can only delete your own recordings"}""")
        repo.deleteResponses.enqueue(ApiResult.Failure(f))
        vm.confirmDelete()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.deleteError)
        assertFalse(s.isDeleting)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `DL8 confirmDelete bez otwartego potwierdzenia ignorowane`() = runTest {
        val vm = create()
        vm.confirmDelete()
        advanceUntilIdle()
        assertTrue(repo.deleteCalls.isEmpty())
        assertFalse(vm.uiState.value.isDeleting)

        vm.requestDelete()
        vm.cancelDelete()
        vm.confirmDelete()
        advanceUntilIdle()
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `DL8 confirmDelete i requestDelete w trakcie usuwania ignorowane`() = runTest {
        val vm = create()
        vm.requestDelete()
        repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()

        vm.requestDelete()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.confirmDelete)
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(1, repo.deleteCalls.size)
        assertTrue(vm.uiState.value.isDeleting)
    }

    @Test
    fun `DL9 startEdit w trakcie usuwania ignorowane`() = runTest {
        val vm = create()
        vm.requestDelete()
        repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()
        vm.startEdit()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isEditing)
    }

    @Test
    fun `DL9 save w trakcie usuwania ignorowane`() = runTest {
        val vm = editing()
        vm.onTitleChange("Nowy")
        vm.requestDelete()
        repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isDeleting)
        vm.save()
        advanceUntilIdle()
        assertTrue(repo.updateCalls.isEmpty())
        assertFalse(vm.uiState.value.isSaving)
    }
}
