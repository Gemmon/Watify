package app.watify.ui.account

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.ui.navigation.ReturnTarget
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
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
class LoginViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val account = FakeAccountRepository()

    private fun TestScope.create(returnTo: ReturnTarget = ReturnTarget.Back): LoginViewModel {
        val vm = LoginViewModel(account, FakeErrorTranslator(), returnTo)
        advanceUntilIdle()
        return vm
    }

    @Test
    fun `AU1 nowy LoginViewModel ma pusty stan`() = runTest {
        val vm = create()
        val s = vm.uiState.value
        assertEquals("", s.email)
        assertEquals("", s.password)
        assertNull(s.emailError)
        assertNull(s.passwordError)
        assertNull(s.error)
        assertFalse(s.isSubmitting)
    }

    @Test
    fun `AU2 zmiana pola przed submit nie pokazuje bledu`() = runTest {
        val vm = create()
        vm.onEmailChange("x")
        assertEquals("x", vm.uiState.value.email)
        assertNull(vm.uiState.value.emailError)
    }

    @Test
    fun `AU3 submit z pustymi polami`() = runTest {
        val vm = create()
        vm.submit()
        advanceUntilIdle()
        assertEquals("Podaj adres e-mail", vm.uiState.value.emailError)
        assertEquals("Podaj hasło", vm.uiState.value.passwordError)
        assertTrue(account.loginCalls.isEmpty())
    }

    @Test
    fun `AU4 submit z niepoprawnym e-mailem`() = runTest {
        val vm = create()
        vm.onEmailChange("nie-email")
        vm.onPasswordChange("abc")
        vm.submit()
        advanceUntilIdle()
        assertEquals("To nie wygląda na poprawny adres e-mail", vm.uiState.value.emailError)
        assertTrue(account.loginCalls.isEmpty())
    }

    @Test
    fun `AU5 po bledzie poprawienie e-maila czysci blad`() = runTest {
        val vm = create()
        vm.onEmailChange("nie-email")
        vm.onPasswordChange("abc")
        vm.submit()
        advanceUntilIdle()
        vm.onEmailChange("jan@example.com")
        assertNull(vm.uiState.value.emailError)
    }

    @Test
    fun `AU5 po pierwszym submit bledy przeliczane przy zmianie pola`() = runTest {
        val vm = create()
        vm.submit()
        advanceUntilIdle()
        vm.onEmailChange("nie-email")
        assertEquals("To nie wygląda na poprawny adres e-mail", vm.uiState.value.emailError)
        vm.onPasswordChange("x")
        assertNull(vm.uiState.value.passwordError)
    }

    @Test
    fun `AU6 poprawne logowanie`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        vm.onEmailChange("  jan@example.com ")
        vm.onPasswordChange("abc")
        val gate = account.loginResponses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSubmitting)
        assertEquals(listOf("jan@example.com" to "abc"), account.loginCalls)

        gate.complete(ApiResult.Success(JAN))
        advanceUntilIdle()
        assertEquals(listOf(AuthEffect.Done(ReturnTarget.Back)), effects)
        assertFalse(vm.uiState.value.isSubmitting)
    }

    @Test
    fun `AU7 porazka logowania`() = runTest {
        val failures = listOf(
            ApiFailure.Http(401, null),
            ApiFailure.Http(422, null),
            ApiFailure.Http(429, null),
            ApiFailure.Network,
        )
        for (f in failures) {
            val vm = create()
            val effects = collectAll(vm.effects)
            vm.onEmailChange("jan@example.com")
            vm.onPasswordChange("abc")
            account.loginResponses.enqueue(ApiResult.Failure(f))
            vm.submit()
            advanceUntilIdle()
            val s = vm.uiState.value
            assertEquals(t(f), s.error)
            assertFalse(s.isSubmitting)
            assertTrue(effects.isEmpty())
            assertEquals("jan@example.com", s.email)
            assertEquals("abc", s.password)

            // Zmiana dowolnego pola czyści `error` (reguła ogólna AU).
            vm.onPasswordChange("abcd")
            assertNull(vm.uiState.value.error)
        }
    }

    @Test
    fun `AU8 submit w trakcie wysylania jest ignorowany`() = runTest {
        val vm = create()
        vm.onEmailChange("jan@example.com")
        vm.onPasswordChange("abc")
        account.loginResponses.enqueueGate()
        vm.submit()
        advanceUntilIdle()
        vm.submit()
        advanceUntilIdle()
        assertEquals(1, account.loginCalls.size)
    }

    @Test
    fun `AU15 logowanie z returnTo Upload`() = runTest {
        val vm = create(ReturnTarget.Upload)
        val effects = collectAll(vm.effects)
        vm.onEmailChange("jan@example.com")
        vm.onPasswordChange("abc")
        account.loginResponses.enqueue(ApiResult.Success(JAN))
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf(AuthEffect.Done(ReturnTarget.Upload)), effects)
    }
}
