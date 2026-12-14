package app.watify.ui.upload

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeUploadRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.picked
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

@OptIn(ExperimentalCoroutinesApi::class)
class UploadViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val upload = FakeUploadRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private val formatError = "Nieobsługiwany format. Dozwolone: .mp3, .wav, .ogg, .m4a, .aac, .flac"

    private fun TestScope.create(): UploadViewModel {
        val vm = UploadViewModel(upload, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    // --- sesja ---

    @Test
    fun `UP1 gosc przy utworzeniu dostaje RequireLogin`() = runTest {
        account.session.value = SessionState.Guest
        val vm = create()
        val effects = collectAll(vm.effects)
        advanceUntilIdle()
        assertEquals(listOf(UploadEffect.RequireLogin), effects)
    }

    @Test
    fun `UP2 Loading potem LoggedIn bez efektu i z authorName`() = runTest {
        account.session.value = SessionState.Loading
        val vm = create()
        val effects = collectAll(vm.effects)
        advanceUntilIdle()
        assertTrue(effects.isEmpty())

        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertTrue(effects.isEmpty())
        assertEquals("Jan K", vm.uiState.value.authorName)
    }

    @Test
    fun `UP3 przejscie w Guest daje RequireLogin za kazdym razem`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        advanceUntilIdle()
        assertTrue(effects.isEmpty())

        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(listOf(UploadEffect.RequireLogin), effects)

        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(listOf(UploadEffect.RequireLogin, UploadEffect.RequireLogin), effects)
    }

    // --- walidacja pliku ---

    @Test
    fun `UP4 plik txt daje blad formatu`() = runTest {
        val vm = create()
        vm.onTitleChange("Demo")
        vm.onFileSelected(picked("notatki.txt"))
        advanceUntilIdle()
        assertEquals(formatError, vm.uiState.value.fileError)
        assertFalse(vm.uiState.value.canSubmit)
    }

    @Test
    fun `UP5 rozszerzenia bez rozrozniania wielkosci liter i od ostatniej kropki`() = runTest {
        val vm = create()
        vm.onTitleChange("Demo")
        vm.onFileSelected(picked("SONG.MP3"))
        assertNull(vm.uiState.value.fileError)
        vm.onFileSelected(picked("a.b.flac"))
        assertNull(vm.uiState.value.fileError)
        vm.onFileSelected(picked("plik"))
        assertEquals(formatError, vm.uiState.value.fileError)
    }

    @Test
    fun `UP6 limit rozmiaru`() = runTest {
        val vm = create()
        vm.onTitleChange("Demo")
        vm.onFileSelected(picked("a.mp3", sizeBytes = 104857600))
        assertNull(vm.uiState.value.fileError)
        vm.onFileSelected(picked("a.mp3", sizeBytes = 126353408))
        assertEquals("Plik ma 120,5 MB — limit to 100 MB", vm.uiState.value.fileError)
        assertFalse(vm.uiState.value.canSubmit)
    }

    @Test
    fun `UP7 nieznany rozmiar jest dozwolony`() = runTest {
        val vm = create()
        vm.onTitleChange("Demo")
        vm.onFileSelected(picked("a.mp3", sizeBytes = null))
        assertNull(vm.uiState.value.fileError)
        assertTrue(vm.uiState.value.canSubmit)
    }

    // --- tytuł z nazwy pliku ---

    @Test
    fun `UP8 pusty tytul uzupelniany nazwa pliku bez rozszerzenia`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("Moje demo.mp3"))
        assertEquals("Moje demo", vm.uiState.value.title)
    }

    @Test
    fun `UP8 tytul z samych spacji uzupelniany nazwa pliku`() = runTest {
        val vm = create()
        vm.onTitleChange("   ")
        vm.onFileSelected(picked("Moje demo.mp3"))
        assertEquals("Moje demo", vm.uiState.value.title)
    }

    @Test
    fun `UP8 usuwane jest tylko ostatnie rozszerzenie`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.b.flac"))
        assertEquals("a.b", vm.uiState.value.title)
    }

    @Test
    fun `UP8 tytul z nazwy pliku najwyzej 200 znakow`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("x".repeat(250) + ".mp3"))
        assertEquals("x".repeat(200), vm.uiState.value.title)
    }

    @Test
    fun `UP8 niepusty tytul bez zmian`() = runTest {
        val vm = create()
        vm.onTitleChange("Mój tytuł")
        vm.onFileSelected(picked("Moje demo.mp3"))
        assertEquals("Mój tytuł", vm.uiState.value.title)
    }

    // --- submit ---

    @Test
    fun `UP9 submit z tytulem ze spacji`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.mp3"))
        vm.onTitleChange("   ")
        vm.submit()
        advanceUntilIdle()
        assertEquals("Podaj tytuł", vm.uiState.value.titleError)
        assertTrue(upload.calls.isEmpty())
    }

    @Test
    fun `UP10 submit bez pliku`() = runTest {
        val vm = create()
        vm.onTitleChange("Demo")
        vm.submit()
        advanceUntilIdle()
        assertEquals("Wybierz plik", vm.uiState.value.fileError)
        assertTrue(upload.calls.isEmpty())
    }

    @Test
    fun `UP11 submit z tytulem 201 znakow`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.mp3"))
        vm.onTitleChange("a".repeat(201))
        vm.submit()
        advanceUntilIdle()
        assertEquals("Tytuł może mieć najwyżej 200 znaków", vm.uiState.value.titleError)
        assertTrue(upload.calls.isEmpty())
    }

    @Test
    fun `UP11 tytul 200 znakow jest poprawny`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.mp3"))
        vm.onTitleChange("a".repeat(200))
        upload.responses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        assertNull(vm.uiState.value.titleError)
        assertEquals(1, upload.calls.size)
    }

    @Test
    fun `UP12 submit z bledem formatu nie wysyla`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("notatki.txt"))
        vm.onTitleChange("Demo")
        vm.submit()
        advanceUntilIdle()
        assertTrue(upload.calls.isEmpty())
    }

    @Test
    fun `UP12 submit ze zbyt duzym plikiem nie wysyla`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.mp3", sizeBytes = 126353408))
        vm.onTitleChange("Demo")
        vm.submit()
        advanceUntilIdle()
        assertTrue(upload.calls.isEmpty())
    }

    @Test
    fun `UP13 poprawne wyslanie`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        val file = picked("a.mp3")
        vm.onFileSelected(file)
        vm.onTitleChange("  Demo  ")
        assertTrue(vm.uiState.value.canSubmit)
        val gate = upload.responses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.isSending)
        assertFalse(vm.uiState.value.canSubmit)
        assertEquals(listOf("Demo" to file), upload.calls)

        gate.complete(ApiResult.Success(rec("new-id")))
        advanceUntilIdle()
        assertEquals(listOf(UploadEffect.Uploaded("new-id")), effects)
        assertFalse(vm.uiState.value.isSending)
    }

    @Test
    fun `UP14 porazka wysylania`() = runTest {
        for (f in listOf(ApiFailure.Http(413, null), ApiFailure.Http(415, null), ApiFailure.Http(401, null))) {
            val vm = create()
            val effects = collectAll(vm.effects)
            val file = picked("a.mp3")
            vm.onFileSelected(file)
            vm.onTitleChange("Demo")
            upload.responses.enqueue(ApiResult.Failure(f))
            vm.submit()
            advanceUntilIdle()
            val s = vm.uiState.value
            assertEquals(t(f), s.error)
            assertFalse(s.isSending)
            assertEquals("Demo", s.title)
            assertEquals(file, s.file)
            assertTrue(effects.none { it is UploadEffect.Uploaded })
        }
    }

    @Test
    fun `UP15 submit w trakcie wysylania jest ignorowany`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.mp3"))
        vm.onTitleChange("Demo")
        upload.responses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        vm.submit()
        advanceUntilIdle()
        assertEquals(1, upload.calls.size)
    }

    @Test
    fun `UP16 zmiana tytulu czysci titleError`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.mp3"))
        vm.onTitleChange("   ")
        vm.submit()
        advanceUntilIdle()
        assertEquals("Podaj tytuł", vm.uiState.value.titleError)
        vm.onTitleChange("Nowy")
        assertNull(vm.uiState.value.titleError)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `UP16 zmiana tytulu czysci blad z API`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("a.mp3"))
        vm.onTitleChange("Demo")
        upload.responses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.submit()
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        vm.onTitleChange("Demo 2")
        assertNull(vm.uiState.value.error)
        assertNull(vm.uiState.value.titleError)
    }

    @Test
    fun `UP17 wybor nowego pliku przelicza fileError i czysci error`() = runTest {
        val vm = create()
        vm.onTitleChange("Demo")
        vm.onFileSelected(picked("a.mp3"))
        upload.responses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.submit()
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)

        vm.onFileSelected(picked("notatki.txt"))
        assertEquals(formatError, vm.uiState.value.fileError)
        assertNull(vm.uiState.value.error)

        val good = picked("b.wav")
        vm.onFileSelected(good)
        assertNull(vm.uiState.value.fileError)
        assertEquals(good, vm.uiState.value.file)
    }

    @Test
    fun `UP17 wybor pliku po bledzie Wybierz plik`() = runTest {
        val vm = create()
        vm.onTitleChange("Demo")
        vm.submit()
        advanceUntilIdle()
        assertEquals("Wybierz plik", vm.uiState.value.fileError)
        vm.onFileSelected(picked("a.mp3"))
        assertNull(vm.uiState.value.fileError)
    }

    @Test
    fun `UP18 anulowany wybor nie zmienia stanu`() = runTest {
        val vm = create()
        vm.onFileSelected(picked("notatki.txt"))
        vm.onTitleChange("Demo")
        val before = vm.uiState.value
        vm.onFileSelected(null)
        advanceUntilIdle()
        assertEquals(before, vm.uiState.value)
    }
}
