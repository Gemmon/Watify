package app.watify.ui.common

import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.account.SessionState
import app.watify.ui.testing.BOB
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.JAN
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.Responses
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.succeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OwnListViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val cursors = mutableListOf<String?>()
    private val responses = Responses<ApiResult<Page<String>>>()

    private fun TestScope.vm(account: FakeAccountRepository, changes: Flow<Unit> = emptyFlow()) = OwnListViewModel<String>(
        account = account,
        translator = FakeErrorTranslator(),
        key = { it },
        changes = changes,
        fetch = { cursor ->
            cursors += cursor
            responses.next()
        },
    ).also { collectAll(it.uiState) }

    @Test
    fun `a guest has no list and nothing is asked`() = runTest {
        val vm = vm(FakeAccountRepository())
        assertTrue(vm.uiState.value.isGuest)
        assertEquals(0, cursors.size)
    }

    @Test
    fun `nothing is asked until the session is known`() = runTest {
        responses.succeed(Page(listOf("a")))
        val account = FakeAccountRepository(SessionState.Loading)
        val vm = vm(account)
        assertEquals(0, cursors.size)
        account.session.value = JAN_IN
        assertFalse(vm.uiState.value.isGuest)
        assertEquals(listOf("a"), vm.uiState.value.list.items)
    }

    @Test
    fun `a signed-in user sees the pages of the list`() = runTest {
        responses.succeed(Page(listOf("a"), "c1"))
        responses.succeed(Page(listOf("a", "b")))
        val vm = vm(FakeAccountRepository(JAN_IN))
        vm.loadMore()
        assertEquals(listOf(null, "c1"), cursors)
        assertEquals(listOf("a", "b"), vm.uiState.value.list.items)
    }

    @Test
    fun `another user starts the list anew`() = runTest {
        responses.succeed(Page(listOf("a"), "c1"))
        val late = responses.enqueueGate()
        val bobs = responses.enqueueGate()
        val account = FakeAccountRepository(JAN_IN)
        val vm = vm(account)
        vm.loadMore()
        account.session.value = SessionState.LoggedIn(BOB)
        assertEquals(emptyList<String>(), vm.uiState.value.list.items)
        late.complete(ApiResult.Success(Page(listOf("b"))))
        bobs.complete(ApiResult.Success(Page(listOf("x"))))
        assertEquals(listOf("x"), vm.uiState.value.list.items)
    }

    @Test
    fun `new data of the same user does not read the list again`() = runTest {
        responses.succeed(Page(listOf("a")))
        val account = FakeAccountRepository(JAN_IN)
        val vm = vm(account)
        account.session.value = SessionState.LoggedIn(JAN.copy(displayName = "Janek"))
        assertEquals(1, cursors.size)
        assertEquals(listOf("a"), vm.uiState.value.list.items)
    }

    @Test
    fun `logging out empties the list`() = runTest {
        responses.succeed(Page(listOf("a")))
        val account = FakeAccountRepository(JAN_IN)
        val vm = vm(account)
        account.session.value = SessionState.Guest
        assertTrue(vm.uiState.value.isGuest)
        assertEquals(emptyList<String>(), vm.uiState.value.list.items)
    }

    @Test
    fun `entering reads once and coming back reads again`() = runTest {
        responses.succeed(Page(listOf("a")))
        responses.succeed(Page(listOf("b")))
        val vm = vm(FakeAccountRepository(JAN_IN))
        vm.onResume()
        assertEquals(1, cursors.size)
        vm.onResume()
        assertEquals(2, cursors.size)
        assertEquals(listOf("b"), vm.uiState.value.list.items)
    }

    @Test
    fun `a change reads the list again, but not for a guest`() = runTest {
        responses.succeed(Page(listOf("a")))
        responses.succeed(Page(listOf("b", "a")))
        val changes = MutableSharedFlow<Unit>()
        val account = FakeAccountRepository(JAN_IN)
        val vm = vm(account, changes)
        changes.emit(Unit)
        assertEquals(listOf("b", "a"), vm.uiState.value.list.items)
        account.session.value = SessionState.Guest
        changes.emit(Unit)
        assertEquals(2, cursors.size)
    }
}
