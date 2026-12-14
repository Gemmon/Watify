package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.recordings.Visibility
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakePlaylistsRepository.CreateCall
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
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

/** NP1–NP9 w docs/mobile-spec.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class NewPlaylistViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repo = FakePlaylistsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private val emptyName = "Podaj nazwę playlisty"
    private val longName = "Nazwa może mieć najwyżej 100 znaków"
    private val longDescription = "Opis może mieć najwyżej 500 znaków"

    private fun TestScope.create(session: SessionState = SessionState.LoggedIn(JAN)): NewPlaylistViewModel {
        account.session.value = session
        val vm = NewPlaylistViewModel(repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.fill(vm: NewPlaylistViewModel, name: String, description: String = "", visibility: Visibility? = null) {
        vm.onNameChange(name)
        vm.onDescriptionChange(description)
        if (visibility != null) vm.onVisibilityChange(visibility)
        advanceUntilIdle()
    }

    private fun TestScope.submit(vm: NewPlaylistViewModel) {
        vm.submit()
        advanceUntilIdle()
    }

    @Test
    fun `NP1 nowy VM - stan domyslny`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        advanceUntilIdle()
        assertEquals(NewPlaylistUiState(), vm.uiState.value)
        assertEquals(Visibility.Public, vm.uiState.value.visibility)
        assertTrue(repo.calls.isEmpty())
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `NP2 gosc przy utworzeniu - RequireLogin`() = runTest {
        val vm = create(SessionState.Guest)
        val effects = collectAll(vm.effects)
        advanceUntilIdle()
        assertEquals(listOf<NewPlaylistEffect>(NewPlaylistEffect.RequireLogin), effects)
    }

    @Test
    fun `NP2 kazde przejscie w Guest daje RequireLogin`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(listOf<NewPlaylistEffect>(NewPlaylistEffect.RequireLogin), effects)

        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(listOf(NewPlaylistEffect.RequireLogin, NewPlaylistEffect.RequireLogin), effects)
    }

    @Test
    fun `NP2 Loading - brak efektu`() = runTest {
        val vm = create(SessionState.Loading)
        val effects = collectAll(vm.effects)
        advanceUntilIdle()
        assertTrue(effects.isEmpty())

        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        account.session.value = SessionState.Loading
        advanceUntilIdle()
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `NP3 zmiana nazwy czysci nameError`() = runTest {
        val vm = create()
        fill(vm, "  ", "x".repeat(501))
        submit(vm)
        assertEquals(emptyName, vm.uiState.value.nameError)

        vm.onNameChange("x")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("x", s.name)
        assertNull(s.nameError)
        // LUKA: spec mówi „odpowiednio” — przyjęto, że błąd drugiego pola zostaje.
        assertEquals(longDescription, s.descriptionError)
        assertNull(s.error)
    }

    @Test
    fun `NP3 zmiana opisu czysci descriptionError`() = runTest {
        val vm = create()
        fill(vm, "  ", "x".repeat(501))
        submit(vm)

        vm.onDescriptionChange("y")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("y", s.description)
        assertNull(s.descriptionError)
        assertEquals(emptyName, s.nameError)
        assertNull(s.error)
    }

    @Test
    fun `NP3 zmiana widocznosci`() = runTest {
        val vm = create()
        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertEquals(Visibility.Unlisted, vm.uiState.value.visibility)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `NP3 zmiany pol czyszcza blad z API`() = runTest {
        val vm = create()
        fill(vm, "Bieganie")
        repo.createResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        repo.createResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        repo.createResponses.enqueue(ApiResult.Failure(ApiFailure.Network))

        submit(vm)
        vm.onNameChange("x")
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)

        submit(vm)
        vm.onDescriptionChange("y")
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)

        submit(vm)
        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `NP4 pusta nazwa i za dlugi opis - oba bledy naraz`() = runTest {
        val vm = create()
        fill(vm, "  ", "x".repeat(501))
        submit(vm)
        val s = vm.uiState.value
        assertEquals(emptyName, s.nameError)
        assertEquals(longDescription, s.descriptionError)
        assertFalse(s.isSaving)
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `NP4 za dluga nazwa`() = runTest {
        val vm = create()
        fill(vm, "x".repeat(101))
        submit(vm)
        assertEquals(longName, vm.uiState.value.nameError)
        assertNull(vm.uiState.value.descriptionError)
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `NP5 udane utworzenie - efekt Created`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        fill(vm, "  Bieganie ", "  ")
        val gate = repo.createResponses.enqueueGate()
        submit(vm)
        var s = vm.uiState.value
        assertTrue(s.isSaving)
        assertNull(s.error)
        assertEquals(listOf(CreateCall("Bieganie", null, Visibility.Public)), repo.createCalls)

        gate.complete(ApiResult.Success(summary("p9", name = "Bieganie")))
        advanceUntilIdle()
        assertEquals(listOf<NewPlaylistEffect>(NewPlaylistEffect.Created("p9")), effects)
        s = vm.uiState.value
        assertTrue(s.isSaving)
    }

    @Test
    fun `NP6 opis i widocznosc Unlisted`() = runTest {
        val vm = create()
        fill(vm, "  Bieganie ", " opis ", Visibility.Unlisted)
        repo.createResponses.enqueueGate()
        submit(vm)
        assertEquals(listOf(CreateCall("Bieganie", "opis", Visibility.Unlisted)), repo.createCalls)
    }

    @Test
    fun `NP7 porazka create`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        fill(vm, "  Bieganie ", " opis ", Visibility.Unlisted)
        val f = ApiFailure.Http(500, null)
        repo.createResponses.enqueue(ApiResult.Failure(f))
        submit(vm)
        val s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isSaving)
        assertEquals("  Bieganie ", s.name)
        assertEquals(" opis ", s.description)
        assertEquals(Visibility.Unlisted, s.visibility)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `NP8 submit i zmiany pol w trakcie zapisu ignorowane`() = runTest {
        val vm = create()
        fill(vm, "Bieganie", "opis")
        repo.createResponses.enqueueGate()
        submit(vm)
        submit(vm)
        vm.onNameChange("Inna")
        vm.onDescriptionChange("inny")
        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertEquals(1, repo.createCalls.size)
        val s = vm.uiState.value
        assertEquals("Bieganie", s.name)
        assertEquals("opis", s.description)
        assertEquals(Visibility.Public, s.visibility)
        assertTrue(s.isSaving)
    }

    @Test
    fun `NP9 submit jako gosc - RequireLogin bez create`() = runTest {
        val vm = create(SessionState.Guest)
        val effects = collectAll(vm.effects)
        advanceUntilIdle()
        val before = effects.size // RequireLogin z utworzenia (NP2)
        fill(vm, "Bieganie")
        submit(vm)
        assertEquals(before + 1, effects.size)
        assertEquals(NewPlaylistEffect.RequireLogin, effects.last())
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `NP9 submit przy Loading ignorowany`() = runTest {
        val vm = create(SessionState.Loading)
        val effects = collectAll(vm.effects)
        fill(vm, "Bieganie")
        submit(vm)
        assertTrue(effects.isEmpty())
        assertTrue(repo.calls.isEmpty())
        assertFalse(vm.uiState.value.isSaving)
    }
}
