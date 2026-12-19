package app.watify.ui.update

import android.content.ActivityNotFoundException
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.data.update.ReleaseInfo
import app.watify.data.update.ReleaseSource
import app.watify.data.update.UpdateChecker
import app.watify.data.update.UpdateMemory
import app.watify.data.update.UpdateStore
import app.watify.ui.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** V1 to V6 as the screens see them: the dialog and the row in Settings. */
class UpdateViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private var answer: ApiResult<ReleaseInfo?> = ApiResult.Success(null)
    private var gate: CompletableDeferred<Unit>? = null
    private var asked = 0
    private val store = object : UpdateStore {
        var memory = UpdateMemory()
        override suspend fun load() = memory
        override suspend fun saveAnswer(at: Long) {
            memory = memory.copy(lastAnswerAt = at)
        }

        override suspend fun saveLater(versionCode: Int, at: Long) {
            memory = memory.copy(laterVersionCode = versionCode, laterAt = at)
        }
    }
    private val checker = UpdateChecker(
        source = ReleaseSource {
            asked++
            gate?.await()
            answer
        },
        store = store,
        clock = Clock { 10_000_000_000L },
        installedCode = 10,
        sdkInt = 34,
    )

    private fun vm() = UpdateViewModel(checker)
    private fun release(code: Int) = ReleaseInfo(code, "1.0.$code", "Notes", 26)

    @Test
    fun `nothing shows before anything is checked`() {
        assertEquals(UpdateUiState(), vm().uiState.value)
    }

    @Test
    fun `an update found at start opens the dialog and is kept for Settings`() = runTest {
        answer = ApiResult.Success(release(11))
        val vm = vm()
        vm.onForeground()
        assertEquals(release(11), vm.uiState.value.offer)
        assertEquals(release(11), vm.uiState.value.available)
        assertEquals(CheckStatus.Idle, vm.uiState.value.status)
    }

    @Test
    fun `no update, a failure and a check that is not due show nothing`() = runTest {
        val vm = vm()
        answer = ApiResult.Failure(ApiFailure.Network)
        vm.onForeground()
        assertEquals(UpdateUiState(), vm.uiState.value)
        answer = ApiResult.Success(release(10))
        vm.onForeground()
        assertEquals(UpdateUiState(), vm.uiState.value)
        store.memory = UpdateMemory(lastAnswerAt = 10_000_000_000L)
        answer = ApiResult.Success(release(11))
        val again = vm()
        again.onForeground()
        assertEquals(UpdateUiState(), again.uiState.value)
    }

    @Test
    fun `Later closes the dialog, stores the version, and Settings still knows the update`() = runTest {
        answer = ApiResult.Success(release(11))
        val vm = vm()
        vm.onForeground()
        vm.later()
        assertNull(vm.uiState.value.offer)
        assertEquals(release(11), vm.uiState.value.available)
        assertEquals(11, store.memory.laterVersionCode)
    }

    @Test
    fun `back closes the dialog and stores nothing`() = runTest {
        answer = ApiResult.Success(release(11))
        val vm = vm()
        vm.onForeground()
        vm.dismiss()
        assertNull(vm.uiState.value.offer)
        assertNull(store.memory.laterVersionCode)
    }

    @Test
    fun `an update that Later put off is not offered again at the next check`() = runTest {
        answer = ApiResult.Success(release(11))
        vm().apply { onForeground(); later() }
        store.memory = store.memory.copy(lastAnswerAt = null)
        val next = vm()
        next.onForeground()
        assertNull(next.uiState.value.offer)
    }

    @Test
    fun `the button goes through checking to up to date`() = runTest {
        answer = ApiResult.Success(release(10))
        gate = CompletableDeferred()
        val vm = vm()
        vm.checkNow()
        assertEquals(CheckStatus.Checking, vm.uiState.value.status)
        vm.checkNow()
        gate!!.complete(Unit)
        assertEquals(1, asked)
        assertEquals(CheckStatus.UpToDate, vm.uiState.value.status)
        assertNull(vm.uiState.value.offer)
    }

    @Test
    fun `no release yet reads as up to date`() = runTest {
        answer = ApiResult.Success(null)
        val vm = vm()
        vm.checkNow()
        assertEquals(CheckStatus.UpToDate, vm.uiState.value.status)
    }

    @Test
    fun `the button finding an update opens the dialog and keeps it for the row`() = runTest {
        answer = ApiResult.Success(release(12))
        val vm = vm()
        vm.checkNow()
        assertEquals(CheckStatus.Idle, vm.uiState.value.status)
        assertEquals(release(12), vm.uiState.value.offer)
        assertEquals(release(12), vm.uiState.value.available)
    }

    @Test
    fun `the button shows a failure, and a later success clears it`() = runTest {
        answer = ApiResult.Failure(ApiFailure.Http(503, null))
        val vm = vm()
        vm.checkNow()
        assertEquals(CheckStatus.Failed, vm.uiState.value.status)
        answer = ApiResult.Success(release(10))
        vm.checkNow()
        assertEquals(CheckStatus.UpToDate, vm.uiState.value.status)
    }

    @Test
    fun `the button checks even right after a check, and even when Later holds that version`() = runTest {
        answer = ApiResult.Success(release(11))
        val vm = vm()
        vm.onForeground()
        vm.later()
        vm.checkNow()
        assertEquals(2, asked)
        assertEquals(release(11), vm.uiState.value.offer)
    }
}

/** V4: where "Download" goes. */
class UpdateDownloadTest {
    @Test
    fun `the link is the stable apk path on the web address, with or without a trailing slash`() {
        assertEquals("https://watify.pages.dev/api/app/android/apk", apkDownloadUrl("https://watify.pages.dev"))
        assertEquals("https://watify.pages.dev/api/app/android/apk", apkDownloadUrl("https://watify.pages.dev/"))
    }

    @Test
    fun `the source and licenses links are the repository and the web licenses page`() {
        assertEquals("https://github.com/Gemmon/Watify", SOURCE_CODE_URL)
        assertEquals("https://watify.pages.dev/legal/licenses", licensesUrl("https://watify.pages.dev/"))
    }

    @Test
    fun `a browser opens it`() {
        val opened = mutableListOf<String>()
        assertTrue(openInBrowser({ opened += it }, "https://x/y"))
        assertEquals(listOf("https://x/y"), opened)
    }

    @Test
    fun `a phone with no browser does not crash`() {
        assertFalse(openInBrowser({ throw ActivityNotFoundException() }, "https://x/y"))
        assertFalse(openInBrowser({ throw IllegalArgumentException() }, "https://x/y"))
    }
}
