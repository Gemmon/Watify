package app.watify.ui.social

import app.watify.core.ApiFailure
import app.watify.data.Page
import app.watify.data.social.Comment
import app.watify.ui.common.SocialEffect
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeCommentsRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeSafetyRepository
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.comment
import app.watify.ui.testing.fail
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Rules C1, C2 and C4. JAN is u1; u2 and u3 are others. */
class CommentsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val comments = FakeCommentsRepository()
    private val safety = FakeSafetyRepository()

    private val reply = comment("r1", authorId = "u3", parentId = "c1")
    private val thread = comment("c1", authorId = "u2", replies = listOf(reply))
    private val own = comment("c2", authorId = "u1")

    private fun TestScope.vm(
        account: FakeAccountRepository = FakeAccountRepository(JAN_IN),
        threads: List<Comment> = listOf(thread, own),
    ): CommentsViewModel {
        comments.listResponses.succeed(Page(threads))
        return CommentsViewModel("t1", comments, account, safety, FakeErrorTranslator()).also { collectAll(it.uiState) }
    }

    private val changes get() = comments.calls.filter { !it.startsWith("list(") }
    private val CommentsViewModel.items get() = uiState.value.threads.items
    private val CommentsViewModel.draft get() = uiState.value.draft

    @Test
    fun `it reads the comments of the track`() = runTest {
        val vm = vm()
        assertEquals(listOf("list(t1,null)"), comments.calls)
        assertEquals(listOf("c1", "c2"), vm.items.map { it.id })
    }

    @Test
    fun `a new comment starts a thread and empties the field`() = runTest {
        comments.addResponses.succeed(comment("c3", authorId = "u1", content = "Nice"))
        val vm = vm()
        vm.onDraftChange(" Nice ")
        vm.submit()
        assertEquals(listOf("add(t1,Nice,null)"), changes)
        assertTrue(vm.items.any { it.id == "c3" })
        assertEquals(CommentDraft(), vm.draft)
    }

    @Test
    fun `a reply goes to its thread`() = runTest {
        comments.addResponses.succeed(comment("r2", authorId = "u1", parentId = "c1"))
        val vm = vm()
        vm.startReply(thread)
        assertEquals("c1", (vm.draft.target as CommentTarget.Reply).threadId)
        vm.onDraftChange("Yes")
        vm.submit()
        assertEquals(listOf("add(t1,Yes,c1)"), changes)
        assertEquals(listOf("r1", "r2"), vm.items.first { it.id == "c1" }.replies.map { it.id })
    }

    @Test
    fun `a reply to a reply goes to the first-level comment`() = runTest {
        val vm = vm()
        vm.startReply(reply)
        assertEquals("c1", (vm.draft.target as CommentTarget.Reply).threadId)
        vm.onDraftChange("Yes")
        vm.submit()
        assertEquals(listOf("add(t1,Yes,c1)"), changes)
    }

    @Test
    fun `an empty or too long comment is not sent`() = runTest {
        val vm = vm()
        for (text in listOf(" ", "x".repeat(2001))) {
            vm.onDraftChange(text)
            vm.submit()
            assertNotNull(vm.draft.error)
        }
        assertEquals(emptyList<String>(), changes)
    }

    @Test
    fun `a failed comment keeps its text`() = runTest {
        comments.addResponses.fail()
        val vm = vm()
        vm.onDraftChange("Nice")
        vm.submit()
        assertEquals("Nice", vm.draft.text)
        assertEquals(t(ApiFailure.Network), vm.draft.error)
        assertFalse(vm.draft.isSending)
    }

    @Test
    fun `a second tap does not send twice`() = runTest {
        val vm = vm()
        vm.onDraftChange("Nice")
        vm.submit()
        vm.submit()
        assertEquals(1, changes.size)
    }

    @Test
    fun `a guest goes to the login screen`() = runTest {
        val vm = vm(FakeAccountRepository())
        val effects = collectAll(vm.effects)
        vm.onDraftChange("Nice")
        vm.submit()
        assertEquals(SocialEffect.RequireLogin, effects.lastOrNull())
        assertEquals(emptyList<String>(), changes)
    }

    @Test
    fun `the author edits in place`() = runTest {
        comments.editResponses.succeed(own.copy(content = "Better", isEdited = true))
        val vm = vm()
        vm.startEdit(own)
        assertEquals(CommentTarget.Edit("c2"), vm.draft.target)
        assertEquals("Comment c2", vm.draft.text)
        vm.onDraftChange("Better")
        vm.submit()
        assertEquals(listOf("edit(c2,Better)"), changes)
        assertEquals("Better", vm.items.first { it.id == "c2" }.content)
        assertEquals(CommentDraft(), vm.draft)
    }

    @Test
    fun `editing a thread keeps its replies`() = runTest {
        val mine = comment("c1", authorId = "u1", replies = listOf(reply))
        // The answer of an edit does not have to carry the replies.
        comments.editResponses.succeed(comment("c1", authorId = "u1", content = "Better"))
        val vm = vm(threads = listOf(mine))
        vm.startEdit(mine)
        vm.onDraftChange("Better")
        vm.submit()
        assertEquals("Better", vm.items.single().content)
        assertEquals(listOf("r1"), vm.items.single().replies.map { it.id })
    }

    @Test
    fun `who may edit, delete and report`() = runTest {
        val vm = vm()
        val state = vm.uiState.value
        assertTrue(state.canEdit(own))
        assertFalse(state.canEdit(thread))
        assertTrue(state.canDelete(own))
        assertFalse(state.canDelete(thread))
        assertFalse(state.canReport(own))
        assertTrue(state.canReport(thread))
        vm.onTrackOwner("u1")
        assertTrue(vm.uiState.value.canDelete(thread))
        assertFalse(vm.uiState.value.canEdit(thread))
    }

    @Test
    fun `a removed comment has no reply and no edit but can be deleted`() = runTest {
        val removed = comment("c9", authorId = "u1", removed = true)
        val vm = vm()
        val state = vm.uiState.value
        assertFalse(state.canReply(removed))
        assertTrue(state.canReply(own))
        assertFalse(state.canEdit(removed))
        assertTrue(state.canDelete(removed))
        vm.startReply(removed)
        vm.startEdit(removed)
        assertEquals(CommentTarget.NewThread, vm.uiState.value.draft.target)
    }

    @Test
    fun `deleting asks first`() = runTest {
        comments.deleteResponses.succeed(Unit)
        val vm = vm()
        vm.requestDelete(own)
        assertEquals("c2", vm.uiState.value.confirmDeleteId)
        vm.cancelDelete()
        assertNull(vm.uiState.value.confirmDeleteId)
        assertEquals(emptyList<String>(), changes)
        vm.requestDelete(own)
        vm.confirmDelete()
        assertEquals(listOf("delete(c2)"), changes)
        assertEquals(listOf("c1"), vm.items.map { it.id })
    }

    @Test
    fun `the owner of the track deletes a reply and its thread stays`() = runTest {
        comments.deleteResponses.succeed(Unit)
        val vm = vm()
        vm.onTrackOwner("u1")
        vm.requestDelete(reply)
        vm.confirmDelete()
        assertEquals(listOf("delete(r1)"), changes)
        val left = vm.items.first { it.id == "c1" }
        assertEquals(emptyList<Comment>(), left.replies)
    }

    @Test
    fun `a failed delete keeps the comment`() = runTest {
        comments.deleteResponses.fail()
        val vm = vm()
        vm.requestDelete(own)
        vm.confirmDelete()
        assertTrue(vm.items.any { it.id == "c2" })
        assertEquals("c2" to t(ApiFailure.Network), vm.uiState.value.deleteError)
        assertNull(vm.uiState.value.deletingId)
    }

    @Test
    fun `comments and replies of a blocked user disappear`() = runTest {
        val vm = vm()
        safety.justBlocked.value = setOf("u3")
        assertEquals(listOf("c1", "c2"), vm.items.map { it.id })
        assertEquals(emptyList<Comment>(), vm.items.first().replies)
        safety.justBlocked.value = setOf("u3", "u2")
        assertEquals(listOf("c2"), vm.items.map { it.id })
    }
}
