package app.watify.ui.social

import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.recordings.Visibility
import app.watify.data.social.CommentPage
import app.watify.ui.testing.ADMIN
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeCommentsRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeUploadRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.comment
import app.watify.ui.testing.picked
import app.watify.ui.testing.rec
import app.watify.ui.upload.UploadViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Własne testy implementującego (CA, UV) — uzupełnienie testów pisanych ze specyfikacji. */
@OptIn(ExperimentalCoroutinesApi::class)
class CommentsAdminImplTest {
    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `CA admin usuwa cudzy, po zmianie na zwyklego potwierdzenie znika`() = runTest {
        val repo = FakeCommentsRepository()
        val account = FakeAccountRepository(SessionState.LoggedIn(ADMIN))
        val foreign = comment("c1", authorId = "u2")
        repo.listResponses.enqueue(ApiResult.Success(CommentPage(listOf(foreign), 1, 0)))
        val vm = CommentsViewModel("rec-1", repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.currentUserIsAdmin)
        assertTrue(vm.uiState.value.canDelete(foreign))
        assertFalse(vm.uiState.value.isOwn(foreign))
        vm.requestDelete("c1")
        assertEquals("c1", vm.uiState.value.confirmDeleteId)
        account.session.value = SessionState.LoggedIn(JAN)
        assertFalse(vm.uiState.value.currentUserIsAdmin)
        assertNull(vm.uiState.value.confirmDeleteId)
        vm.requestDelete("c1")
        assertNull(vm.uiState.value.confirmDeleteId)
    }

    @Test
    fun `UV widocznosc trafia do upload`() = runTest {
        val repo = FakeUploadRepository()
        val vm = UploadViewModel(repo, FakeAccountRepository(SessionState.LoggedIn(JAN)), FakeErrorTranslator())
        assertEquals(Visibility.Public, vm.uiState.value.visibility)
        vm.onVisibilityChange(Visibility.Unlisted)
        vm.onFileSelected(picked("a.mp3"))
        vm.onTitleChange("  Demo  ")
        repo.responses.enqueue(ApiResult.Success(rec("r1")))
        vm.submit()
        advanceUntilIdle()
        assertEquals("Demo", repo.calls.single().first)
        assertEquals(Visibility.Unlisted, repo.visibilityCalls.single())
    }
}
