package app.watify.ui.upload

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.recordings.Visibility
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeUploadRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.picked
import app.watify.ui.testing.rec
import app.watify.ui.testing.t
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** UV1–UV5 w docs/mobile-spec.md (rozszerzenie UP). */
@OptIn(ExperimentalCoroutinesApi::class)
class UploadVisibilityTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val upload = FakeUploadRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))
    private val file = picked("a.mp3")

    private fun TestScope.create(): UploadViewModel {
        val vm = UploadViewModel(upload, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Poprawne dane jak w UP13. */
    private fun UploadViewModel.fill() {
        onFileSelected(file)
        onTitleChange("  Demo  ")
    }

    @Test
    fun `UV1 domyslnie publiczne`() = runTest {
        assertEquals(Visibility.Public, create().uiState.value.visibility)
    }

    @Test
    fun `UV2 zmiana widocznosci`() = runTest {
        val vm = create()
        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertEquals(Visibility.Unlisted, vm.uiState.value.visibility)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `UV2 zmiana widocznosci czysci blad z API`() = runTest {
        val vm = create()
        vm.fill()
        val f = ApiFailure.Http(413, null)
        upload.responses.enqueue(ApiResult.Failure(f))
        vm.submit()
        advanceUntilIdle()
        assertEquals(t(f), vm.uiState.value.error)

        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertEquals(Visibility.Unlisted, vm.uiState.value.visibility)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `UV3 wyslanie z niepubliczna widocznoscia`() = runTest {
        val vm = create()
        vm.fill()
        vm.onVisibilityChange(Visibility.Unlisted)
        upload.responses.enqueue(ApiResult.Success(rec("new-id", visibility = Visibility.Unlisted)))
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf("Demo" to file), upload.calls)
        assertEquals(listOf(Visibility.Unlisted), upload.visibilityCalls)
    }

    @Test
    fun `UV4 wyslanie bez zmiany widocznosci jest publiczne`() = runTest {
        val vm = create()
        vm.fill()
        upload.responses.enqueue(ApiResult.Success(rec("new-id")))
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf("Demo" to file), upload.calls)
        assertEquals(listOf(Visibility.Public), upload.visibilityCalls)
    }

    @Test
    fun `UV5 zmiana widocznosci w trakcie wysylania ignorowana`() = runTest {
        val vm = create()
        vm.fill()
        upload.responses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSending)
        vm.onVisibilityChange(Visibility.Unlisted)
        advanceUntilIdle()
        assertEquals(Visibility.Public, vm.uiState.value.visibility)
        assertEquals(listOf(Visibility.Public), upload.visibilityCalls)
    }
}
