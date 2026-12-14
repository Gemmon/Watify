package app.watify.ui.social

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.social.Comment
import app.watify.data.social.CommentPage
import app.watify.ui.common.SocialEffect
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeCommentsRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.comment
import app.watify.ui.testing.comments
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

/** CM1–CM25 w docs/mobile-spec.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class CommentsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val rid = "rec-1"
    private val repo = FakeCommentsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private val emptyMsg = "Komentarz nie może być pusty"
    private val tooLongMsg = "Komentarz może mieć najwyżej 1000 znaków"

    /** Własny komentarz zalogowanego JAN (id "u1"). */
    private fun own(id: String) = comment(id, authorId = JAN.id)

    private fun page(items: List<Comment>, total: Int, offset: Int = 0) =
        ApiResult.Success(CommentPage(items, total, offset))

    private fun TestScope.create(session: SessionState = SessionState.LoggedIn(JAN)): CommentsViewModel {
        account.session.value = session
        val vm = CommentsViewModel(rid, repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Stan po CM2: 20 z 30 cudzych komentarzy. */
    private fun TestScope.afterFirstPage(session: SessionState = SessionState.LoggedIn(JAN)): CommentsViewModel {
        repo.listResponses.enqueue(page(comments(0, 20), total = 30))
        return create(session)
    }

    /** Lista z własnymi komentarzami o0, o1 i cudzym c0; total 3. */
    private fun TestScope.withOwn(): CommentsViewModel {
        repo.listResponses.enqueue(page(listOf(own("o0"), comment("c0"), own("o1")), total = 3))
        return create()
    }

    // --- Ładowanie ---

    @Test
    fun `CM1 utworzenie VM laduje pierwsza strone`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create()
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(Triple(rid, 20, 0)), repo.listCalls)
    }

    @Test
    fun `CM2 pierwsza strona 20 z 30`() = runTest {
        val vm = afterFirstPage()
        val s = vm.uiState.value
        assertEquals(comments(0, 20), s.items)
        assertEquals(30, s.total)
        assertFalse(s.isLoading)
        assertTrue(s.canLoadMore)
        assertNull(s.error)
    }

    @Test
    fun `CM3 brak komentarzy`() = runTest {
        repo.listResponses.enqueue(page(emptyList(), total = 0))
        val vm = create()
        assertEquals(listOf(Triple(rid, 20, 0)), repo.listCalls)
        val s = vm.uiState.value
        assertTrue(s.items.isEmpty())
        assertFalse(s.canLoadMore)
        assertNull(s.error)
        assertFalse(s.isLoading)
    }

    @Test
    fun `CM4 blad pierwszego ladowania`() = runTest {
        val f = ApiFailure.Network
        repo.listResponses.enqueue(ApiResult.Failure(f))
        val vm = create()
        val s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)
        assertFalse(s.canLoadMore)
    }

    @Test
    fun `CM5 retry po bledzie`() = runTest {
        repo.listResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()
        val gate = repo.listResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(Triple(rid, 20, 0), Triple(rid, 20, 0)), repo.listCalls)

        gate.complete(page(comments(0, 20), total = 30))
        advanceUntilIdle()
        assertEquals(comments(0, 20), vm.uiState.value.items)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `CM6 loadMore dokleja i przyjmuje total z odpowiedzi`() = runTest {
        val vm = afterFirstPage()
        val gate = repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoadingMore)
        assertEquals(Triple(rid, 20, 20), repo.listCalls.last())

        gate.complete(page(comments(20, 11), total = 31, offset = 20))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(comments(0, 31), s.items)
        assertEquals(31, s.total)
        assertFalse(s.isLoadingMore)
        assertFalse(s.canLoadMore)
    }

    @Test
    fun `CM7 loadMore gdy nie mozna doladowac ignorowane`() = runTest {
        repo.listResponses.enqueue(page(comments(0, 5), total = 5))
        val vm = create()
        assertFalse(vm.uiState.value.canLoadMore)
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, repo.listCalls.size)
    }

    @Test
    fun `CM7 loadMore po bledzie pierwszego ladowania ignorowane`() = runTest {
        repo.listResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, repo.listCalls.size)
    }

    @Test
    fun `CM7 loadMore w trakcie pierwszego ladowania ignorowane`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, repo.listCalls.size)
    }

    @Test
    fun `CM7 loadMore w trakcie doladowania ignorowane`() = runTest {
        val vm = afterFirstPage()
        repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(Triple(rid, 20, 0), Triple(rid, 20, 20)), repo.listCalls)
    }

    @Test
    fun `CM8 blad loadMore i ponowienie tego samego offsetu`() = runTest {
        val vm = afterFirstPage()
        val f = ApiFailure.Http(500, null)
        repo.listResponses.enqueue(ApiResult.Failure(f))
        vm.loadMore()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(t(f), s.loadMoreError)
        assertEquals(comments(0, 20), s.items)
        assertFalse(s.isLoadingMore)

        repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.loadMoreError)
        assertEquals(listOf(Triple(rid, 20, 0), Triple(rid, 20, 20), Triple(rid, 20, 20)), repo.listCalls)
    }

    @Test
    fun `CM9 duplikat na doklejanej stronie pominiety`() = runTest {
        repo.listResponses.enqueue(page(comments(0, 20), total = 50))
        val vm = create()
        val second = listOf(comment("c19")) + comments(20, 19)
        repo.listResponses.enqueue(page(second, total = 50, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        val items = vm.uiState.value.items
        assertEquals(comments(0, 39), items)

        // następny offset = items.size
        repo.listResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(Triple(rid, 20, 39), repo.listCalls.last())
    }

    // --- Szkic i wysyłanie ---

    @Test
    fun `CM10 onDraftChange ustawia szkic`() = runTest {
        val vm = afterFirstPage()
        vm.onDraftChange("abc")
        val s = vm.uiState.value
        assertEquals("abc", s.draft)
        assertNull(s.draftError)
        assertNull(s.sendError)
    }

    @Test
    fun `CM10 onDraftChange czysci draftError`() = runTest {
        val vm = afterFirstPage()
        vm.submit()
        advanceUntilIdle()
        assertEquals(emptyMsg, vm.uiState.value.draftError)
        vm.onDraftChange("abc")
        assertNull(vm.uiState.value.draftError)
    }

    @Test
    fun `CM10 onDraftChange czysci sendError`() = runTest {
        val vm = afterFirstPage()
        vm.onDraftChange("abc")
        repo.addResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.submit()
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.sendError)
        vm.onDraftChange("abcd")
        assertNull(vm.uiState.value.sendError)
        assertEquals("abcd", vm.uiState.value.draft)
    }

    @Test
    fun `CM11 gosc submit daje RequireLogin bez add`() = runTest {
        val vm = afterFirstPage(SessionState.Guest)
        val effects = collectAll(vm.effects)
        vm.onDraftChange("abc")
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf(SocialEffect.RequireLogin), effects)
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM12 Loading submit bez efektu i add`() = runTest {
        val vm = afterFirstPage(SessionState.Loading)
        val effects = collectAll(vm.effects)
        vm.onDraftChange("abc")
        vm.submit()
        advanceUntilIdle()
        assertTrue(effects.isEmpty())
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM13 pusty szkic`() = runTest {
        val vm = afterFirstPage()
        vm.submit()
        advanceUntilIdle()
        assertEquals(emptyMsg, vm.uiState.value.draftError)
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM13 szkic z samych bialych znakow`() = runTest {
        val vm = afterFirstPage()
        vm.onDraftChange("  \n ")
        vm.submit()
        advanceUntilIdle()
        assertEquals(emptyMsg, vm.uiState.value.draftError)
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM14 1001 znakow po trim odrzucone`() = runTest {
        val vm = afterFirstPage()
        vm.onDraftChange("  " + "a".repeat(1001) + "  ")
        vm.submit()
        advanceUntilIdle()
        assertEquals(tooLongMsg, vm.uiState.value.draftError)
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM14 1000 znakow otoczonych spacjami wyslane po przycieciu`() = runTest {
        val vm = afterFirstPage()
        val text = "a".repeat(1000)
        vm.onDraftChange("   $text \n")
        repo.addResponses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        assertNull(vm.uiState.value.draftError)
        assertEquals(listOf(rid to text), repo.addCalls)
    }

    @Test
    fun `CM14 1000 emoji liczone jako znaki Unicode`() = runTest {
        val vm = afterFirstPage()
        val text = "😀".repeat(1000) // 😀 ×1000 = 2000 jednostek UTF-16
        assertEquals(2000, text.length)
        vm.onDraftChange(text)
        repo.addResponses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        assertNull(vm.uiState.value.draftError)
        assertEquals(listOf(rid to text), repo.addCalls)
    }

    @Test
    fun `CM15 wyslanie komentarza dodaje go na gore`() = runTest {
        val vm = afterFirstPage()
        val before = vm.uiState.value.items
        vm.onDraftChange("  Świetne!  ")
        val gate = repo.addResponses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.isSending)
        assertNull(s.sendError)
        assertEquals(listOf(rid to "Świetne!"), repo.addCalls)

        val c = comment("nowy", authorId = JAN.id, content = "Świetne!")
        gate.complete(ApiResult.Success(c))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(listOf(c) + before, s.items)
        assertEquals(31, s.total)
        assertEquals("", s.draft)
        assertFalse(s.isSending)
    }

    @Test
    fun `CM15 dodany komentarz bez duplikatu id`() = runTest {
        val vm = afterFirstPage()
        val before = vm.uiState.value.items
        vm.onDraftChange("Hej")
        // Serwer zwraca komentarz o id już obecnym na liście.
        val c = comment("c5", authorId = JAN.id, content = "Hej")
        repo.addResponses.enqueue(ApiResult.Success(c))
        vm.submit()
        advanceUntilIdle()
        val items = vm.uiState.value.items
        assertEquals(listOf(c) + before.filter { it.id != "c5" }, items)
        assertEquals(1, items.count { it.id == "c5" })
    }

    @Test
    fun `CM16 porazka add`() = runTest {
        val vm = afterFirstPage()
        val before = vm.uiState.value.items
        vm.onDraftChange("Hej")
        val f = ApiFailure.Http(500, null)
        repo.addResponses.enqueue(ApiResult.Failure(f))
        vm.submit()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.sendError)
        assertEquals("Hej", s.draft)
        assertFalse(s.isSending)
        assertEquals(before, s.items)
        assertEquals(30, s.total)
    }

    @Test
    fun `CM17 submit w trakcie wysylania ignorowane`() = runTest {
        val vm = afterFirstPage()
        vm.onDraftChange("Hej")
        repo.addResponses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        vm.submit()
        advanceUntilIdle()
        assertEquals(1, repo.addCalls.size)
    }

    @Test
    fun `CM17 submit w trakcie pierwszego ladowania ignorowane`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create()
        vm.onDraftChange("Hej")
        vm.submit()
        advanceUntilIdle()
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM17 submit po bledzie ladowania ignorowane`() = runTest {
        repo.listResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()
        vm.onDraftChange("Hej")
        vm.submit()
        advanceUntilIdle()
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM18 currentUserId sledzi sesje i zachowuje szkic`() = runTest {
        val vm = afterFirstPage()
        assertEquals(JAN.id, vm.uiState.value.currentUserId)
        vm.onDraftChange("szkic")

        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertNull(vm.uiState.value.currentUserId)
        assertEquals("szkic", vm.uiState.value.draft)

        account.session.value = SessionState.Loading
        advanceUntilIdle()
        assertNull(vm.uiState.value.currentUserId)

        val other = JAN.copy(id = "u9")
        account.session.value = SessionState.LoggedIn(other)
        advanceUntilIdle()
        assertEquals("u9", vm.uiState.value.currentUserId)
        assertEquals("szkic", vm.uiState.value.draft)
    }

    // --- Usuwanie ---

    @Test
    fun `CM19 requestDelete wlasnego`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        val s = vm.uiState.value
        assertEquals("o0", s.confirmDeleteId)
        assertNull(s.deleteError)
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `CM19 requestDelete czysci poprzedni deleteError`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        repo.deleteResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals("o0", vm.uiState.value.deleteError?.commentId)

        vm.requestDelete("o1")
        assertEquals("o1", vm.uiState.value.confirmDeleteId)
        assertNull(vm.uiState.value.deleteError)
    }

    @Test
    fun `CM20 requestDelete cudzego lub nieznanego ignorowane`() = runTest {
        val vm = withOwn()
        vm.requestDelete("c0")
        assertNull(vm.uiState.value.confirmDeleteId)
        vm.requestDelete("nie-ma")
        assertNull(vm.uiState.value.confirmDeleteId)
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `CM20 requestDelete jako gosc ignorowane`() = runTest {
        val vm = withOwn()
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        vm.requestDelete("o0")
        assertNull(vm.uiState.value.confirmDeleteId)
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `CM21 cancelDelete`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        vm.cancelDelete()
        advanceUntilIdle()
        assertNull(vm.uiState.value.confirmDeleteId)
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `CM22 confirmDelete usuwa komentarz`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        val gate = repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertNull(s.confirmDeleteId)
        assertEquals("o0", s.deletingId)
        assertEquals(listOf("o0"), repo.deleteCalls)

        gate.complete(ApiResult.Success(Unit))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(listOf("c0", "o1"), s.items.map { it.id })
        assertEquals(2, s.total)
        assertNull(s.deletingId)
    }

    @Test
    fun `CM22 total po usunieciu nie spada ponizej zera`() = runTest {
        repo.listResponses.enqueue(page(listOf(own("o0")), total = 0))
        val vm = create()
        vm.requestDelete("o0")
        repo.deleteResponses.enqueue(ApiResult.Success(Unit))
        vm.confirmDelete()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.items.isEmpty())
        assertEquals(0, vm.uiState.value.total)
    }

    @Test
    fun `CM23 404 przy usuwaniu jak sukces`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o1")
        repo.deleteResponses.enqueue(
            ApiResult.Failure(ApiFailure.Http(404, """{"detail":"Comment not found"}""")),
        )
        vm.confirmDelete()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(listOf("o0", "c0"), s.items.map { it.id })
        assertEquals(2, s.total)
        assertNull(s.deletingId)
        assertNull(s.deleteError)
    }

    @Test
    fun `CM24 inna porazka usuwania zostawia komentarz`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        val f = ApiFailure.Http(500, null)
        repo.deleteResponses.enqueue(ApiResult.Failure(f))
        vm.confirmDelete()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(listOf("o0", "c0", "o1"), s.items.map { it.id })
        assertEquals(3, s.total)
        assertEquals(CommentError("o0", t(f)), s.deleteError)
        assertNull(s.deletingId)
    }

    @Test
    fun `CM25 confirmDelete bez confirmDeleteId ignorowane`() = runTest {
        val vm = withOwn()
        vm.confirmDelete()
        advanceUntilIdle()
        assertTrue(repo.deleteCalls.isEmpty())
        assertNull(vm.uiState.value.deletingId)
    }

    @Test
    fun `CM25 requestDelete i confirmDelete w trakcie usuwania ignorowane`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        repo.deleteResponses.enqueueGate()
        vm.confirmDelete()
        advanceUntilIdle()

        vm.requestDelete("o1")
        assertNull(vm.uiState.value.confirmDeleteId)
        vm.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf("o0"), repo.deleteCalls)
        assertEquals("o0", vm.uiState.value.deletingId)
    }

    // --- Rozstrzygnięcia arbitrażu ---

    @Test
    fun `CM5 retry bez bledu ignorowane`() = runTest {
        val vm = afterFirstPage()
        vm.retry()
        advanceUntilIdle()
        assertEquals(1, repo.listCalls.size)
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(comments(0, 20), vm.uiState.value.items)
    }

    @Test
    fun `CM5 retry w trakcie pierwszego ladowania ignorowane`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create()
        vm.retry()
        advanceUntilIdle()
        assertEquals(1, repo.listCalls.size)
    }

    @Test
    fun `CM5 retry w trakcie retry ignorowane`() = runTest {
        repo.listResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()
        repo.listResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        vm.retry()
        advanceUntilIdle()
        assertEquals(2, repo.listCalls.size)
    }

    @Test
    fun `CM11 gosc z pustym szkicem dostaje RequireLogin`() = runTest {
        val vm = afterFirstPage(SessionState.Guest)
        val effects = collectAll(vm.effects)
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf(SocialEffect.RequireLogin), effects)
        assertTrue(repo.addCalls.isEmpty())
        assertNull(vm.uiState.value.draftError)
    }

    @Test
    fun `CM11 gosc w trakcie ladowania listy dostaje RequireLogin`() = runTest {
        repo.listResponses.enqueueGate()
        val vm = create(SessionState.Guest)
        val effects = collectAll(vm.effects)
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf(SocialEffect.RequireLogin), effects)
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM11 gosc po bledzie ladowania listy dostaje RequireLogin`() = runTest {
        repo.listResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create(SessionState.Guest)
        val effects = collectAll(vm.effects)
        vm.onDraftChange("abc")
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf(SocialEffect.RequireLogin), effects)
        assertTrue(repo.addCalls.isEmpty())
    }

    @Test
    fun `CM18 wylogowanie czysci confirmDeleteId`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        assertEquals("o0", vm.uiState.value.confirmDeleteId)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertNull(vm.uiState.value.currentUserId)
        assertNull(vm.uiState.value.confirmDeleteId)
        vm.confirmDelete()
        advanceUntilIdle()
        assertTrue(repo.deleteCalls.isEmpty())
    }

    @Test
    fun `CM18 zmiana uzytkownika czysci confirmDeleteId`() = runTest {
        val vm = withOwn()
        vm.requestDelete("o0")
        account.session.value = SessionState.LoggedIn(JAN.copy(id = "u9"))
        advanceUntilIdle()
        assertEquals("u9", vm.uiState.value.currentUserId)
        assertNull(vm.uiState.value.confirmDeleteId)
    }
}
