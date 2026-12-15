package app.watify.ui.users

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.users.ListedUser
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeSafetyRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UserListViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val safety = FakeSafetyRepository()

    private fun TestScope.blockedVm() = UserListViewModel(
        FakeErrorTranslator(),
        unblock = { safety.unblock(it) },
        fetch = { cursor -> safety.blocked(20, cursor) },
    ).also {
        collectAll(it.uiState)
        collectAll(it.unblocking)
        collectAll(it.error)
    }

    private fun users(vararg ids: String, next: String? = null) = Page(ids.map { ListedUser(it, "User $it") }, next)
    private val UserListViewModel.ids get() = uiState.value.items.map { it.id }

    @Test
    fun `users come page by page without repeats`() = runTest {
        safety.blockedResponses.succeed(users("u2", next = "c1"))
        safety.blockedResponses.succeed(users("u2", "u3"))
        val vm = blockedVm()
        vm.loadMore()
        assertEquals(listOf("blocked(null)", "blocked(c1)"), safety.calls)
        assertEquals(listOf("u2", "u3"), vm.ids)
    }

    @Test
    fun `an unblocked user leaves the list`() = runTest {
        safety.blockedResponses.succeed(users("u2", "u3"))
        val gate = safety.unblockResponses.enqueueGate()
        val vm = blockedVm()
        vm.unblock("u2")
        assertEquals(setOf("u2"), vm.unblocking.value)
        vm.unblock("u2")
        assertEquals(1, safety.calls.count { it == "unblock(u2)" })
        gate.complete(ApiResult.Success(Unit))
        assertEquals(listOf("u3"), vm.ids)
        assertTrue(vm.unblocking.value.isEmpty())
    }

    @Test
    fun `a failed unblock keeps the user and says why`() = runTest {
        safety.blockedResponses.succeed(users("u2"))
        safety.unblockResponses.fail()
        val vm = blockedVm()
        vm.unblock("u2")
        assertEquals(listOf("u2"), vm.ids)
        assertEquals(t(ApiFailure.Network), vm.error.value)
        assertTrue(vm.unblocking.value.isEmpty())
    }
}
