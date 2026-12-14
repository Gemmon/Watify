package app.watify.ui.social

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.social.Comment
import app.watify.data.social.CommentPage
import app.watify.ui.testing.ADMIN
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeCommentsRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.comment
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

/** CA1–CA5 w docs/mobile-spec.md (rozszerzenie CM o administratora). */
@OptIn(ExperimentalCoroutinesApi::class)
class CommentsViewModelAdminTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val rid = "rec-1"
    private val repo = FakeCommentsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(ADMIN))

    /** c0 — cudzy (u2), j0 — JAN (u1), a0 — administratora (u9). */
    private val foreign = comment("c0", authorId = "u2")
    private val jans = comment("j0", authorId = JAN.id)
    private val admins = comment("a0", authorId = ADMIN.id)

    private fun page(items: List<Comment>, total: Int) = ApiResult.Success(CommentPage(items, total, 0))

    private fun TestScope.create(session: SessionState): CommentsViewModel {
        account.session.value = session
        repo.listResponses.enqueue(page(listOf(foreign, jans, admins), total = 3))
        val vm = CommentsViewModel(rid, repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    @Test
    fun `CA1 administrator moze usuwac cudze komentarze`() = runTest {
        val s = create(SessionState.LoggedIn(ADMIN)).uiState.value
        assertTrue(s.currentUserIsAdmin)
        assertTrue(s.canDelete(foreign))
        assertFalse(s.isOwn(foreign))
        assertTrue(s.canDelete(jans))
        assertFalse(s.isOwn(jans))
        assertTrue(s.canDelete(admins))
        assertTrue(s.isOwn(admins))
    }

    @Test
    fun `CA2 zwykly uzytkownik usuwa tylko wlasne`() = runTest {
        val s = create(SessionState.LoggedIn(JAN)).uiState.value
        assertFalse(s.currentUserIsAdmin)
        for (c in listOf(foreign, jans, admins)) {
            assertEquals(c.id, s.isOwn(c), s.canDelete(c))
        }
        assertTrue(s.canDelete(jans))
        assertFalse(s.canDelete(foreign))
    }

    @Test
    fun `CA2 gosc nie usuwa niczego`() = runTest {
        val s = create(SessionState.Guest).uiState.value
        assertFalse(s.currentUserIsAdmin)
        for (c in listOf(foreign, jans, admins)) {
            assertFalse(c.id, s.canDelete(c))
            assertEquals(c.id, s.isOwn(c), s.canDelete(c))
        }
    }

    @Test
    fun `CA2 zwykly uzytkownik nie moze zazadac usuniecia cudzego (CM20)`() = runTest {
        val vm = create(SessionState.LoggedIn(JAN))
        vm.requestDelete(foreign.id)
        advanceUntilIdle()
        assertNull(vm.uiState.value.confirmDeleteId)
    }

    @Test
    fun `CA3 administrator usuwa cudzy komentarz`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN))
        vm.requestDelete(foreign.id)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(foreign.id, s.confirmDeleteId)
        assertNull(s.deleteError)
        assertTrue(repo.deleteCalls.isEmpty())

        val gate = repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.confirmDeleteId)
        assertEquals(foreign.id, s.deletingId)
        assertEquals(listOf(foreign.id), repo.deleteCalls)

        gate.complete(ApiResult.Success(Unit))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(listOf(jans, admins), s.items)
        assertEquals(2, s.total)
        assertNull(s.deletingId)
    }

    @Test
    fun `CA4 odebrana rola - 403 przy usuwaniu`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN))
        vm.requestDelete(foreign.id)
        val f = ApiFailure.Http(403, """{"detail":"You can only delete your own comments"}""")
        repo.deleteResponses.enqueue(ApiResult.Failure(f))
        vm.confirmDelete()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(CommentError(foreign.id, t(f)), s.deleteError)
        assertNull(s.deletingId)
        assertEquals(listOf(foreign, jans, admins), s.items)
        assertEquals(3, s.total)
    }

    @Test
    fun `CA5 zmiana z administratora na zwyklego uzytkownika zamyka potwierdzenie`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN))
        vm.requestDelete(foreign.id)
        advanceUntilIdle()
        assertEquals(foreign.id, vm.uiState.value.confirmDeleteId)

        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.currentUserIsAdmin)
        assertNull(s.confirmDeleteId)
    }

    @Test
    fun `CA5 utrata roli przez tego samego uzytkownika zamyka potwierdzenie`() = runTest {
        val vm = create(SessionState.LoggedIn(ADMIN))
        vm.requestDelete(foreign.id)
        advanceUntilIdle()
        assertEquals(foreign.id, vm.uiState.value.confirmDeleteId)

        account.session.value = SessionState.LoggedIn(ADMIN.copy(isAdmin = false))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertFalse(s.currentUserIsAdmin)
        assertEquals(ADMIN.id, s.currentUserId)
        assertNull(s.confirmDeleteId)
    }
}
