package app.watify.ui.account

import app.watify.data.account.SessionState
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val account = FakeAccountRepository(SessionState.Loading)

    @Test
    fun `AU16 session odzwierciedla account session`() = runTest {
        val vm = AccountViewModel(account)
        // Aktywny obserwator, jak w UI (collectAsState).
        val seen = collectAll(vm.session)
        advanceUntilIdle()
        assertEquals(SessionState.Loading, vm.session.value)

        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(SessionState.LoggedIn(JAN), vm.session.value)

        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(SessionState.Guest, vm.session.value)
        assertEquals(SessionState.Guest, seen.last())
    }

    @Test
    fun `AU17 logout ustawia isLoggingOut i ignoruje drugie wywolanie`() = runTest {
        account.session.value = SessionState.LoggedIn(JAN)
        val gate = CompletableDeferred<Unit>()
        account.logoutGate = gate
        val vm = AccountViewModel(account)
        advanceUntilIdle()
        assertFalse(vm.isLoggingOut.value)

        vm.logout()
        advanceUntilIdle()
        assertTrue(vm.isLoggingOut.value)
        assertEquals(1, account.logoutCount)

        vm.logout()
        advanceUntilIdle()
        assertEquals(1, account.logoutCount)

        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.isLoggingOut.value)
        assertEquals(1, account.logoutCount)
    }
}
