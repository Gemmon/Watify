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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RegisterViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val account = FakeAccountRepository()

    private fun TestScope.create(returnTo: ReturnTarget = ReturnTarget.Back): RegisterViewModel {
        val vm = RegisterViewModel(account, FakeErrorTranslator(), returnTo)
        advanceUntilIdle()
        return vm
    }

    /** Wypełnia formularz i wysyła. */
    private fun TestScope.submit(
        vm: RegisterViewModel,
        email: String = "jan@example.com",
        name: String = "Jan K",
        password: String = "tajnehaslo",
    ) {
        vm.onEmailChange(email)
        vm.onDisplayNameChange(name)
        vm.onPasswordChange(password)
        vm.submit()
        advanceUntilIdle()
    }

    @Test
    fun `AU9 nazwa za krotka po trim`() = runTest {
        val vm = create()
        submit(vm, name = "  ab  ")
        assertEquals("Nazwa musi mieć co najmniej 3 znaki", vm.uiState.value.displayNameError)
        assertTrue(account.registerCalls.isEmpty())
    }

    @Test
    fun `AU9 nazwa 31 znakow`() = runTest {
        val vm = create()
        submit(vm, name = "a".repeat(31))
        assertEquals("Nazwa może mieć najwyżej 30 znaków", vm.uiState.value.displayNameError)
        assertTrue(account.registerCalls.isEmpty())
    }

    @Test
    fun `AU9 nazwa z samych spacji`() = runTest {
        val vm = create()
        submit(vm, name = "     ")
        assertEquals("Nazwa musi mieć co najmniej 3 znaki", vm.uiState.value.displayNameError)
        assertTrue(account.registerCalls.isEmpty())
    }

    @Test
    fun `AU10 haslo 7 znakow`() = runTest {
        val vm = create()
        submit(vm, password = "a".repeat(7))
        assertEquals("Hasło musi mieć co najmniej 8 znaków", vm.uiState.value.passwordError)
        assertTrue(account.registerCalls.isEmpty())
    }

    @Test
    fun `AU10 haslo 129 znakow`() = runTest {
        val vm = create()
        submit(vm, password = "a".repeat(129))
        assertEquals("Hasło może mieć najwyżej 128 znaków", vm.uiState.value.passwordError)
        assertTrue(account.registerCalls.isEmpty())
    }

    @Test
    fun `AU11 dlugosc liczona w code pointach`() = runTest {
        val vm = create()
        submit(vm, name = "😀😀😀", password = "😀😀😀😀😀😀😀")
        assertEquals("Hasło musi mieć co najmniej 8 znaków", vm.uiState.value.passwordError)
        assertNull(vm.uiState.value.displayNameError)
        assertTrue(account.registerCalls.isEmpty())
    }

    @Test
    fun `AU12 wartosci graniczne sa poprawne - haslo 8 i nazwa 3`() = runTest {
        val vm = create()
        account.registerResponses.enqueueGate()
        submit(vm, name = "abc", password = "a".repeat(8))
        assertNull(vm.uiState.value.passwordError)
        assertNull(vm.uiState.value.displayNameError)
        assertNull(vm.uiState.value.emailError)
        assertEquals(1, account.registerCalls.size)
    }

    @Test
    fun `AU12 wartosci graniczne sa poprawne - haslo 128 i nazwa 30`() = runTest {
        val vm = create()
        account.registerResponses.enqueueGate()
        submit(vm, name = "a".repeat(30), password = "a".repeat(128))
        assertNull(vm.uiState.value.passwordError)
        assertNull(vm.uiState.value.displayNameError)
        assertNull(vm.uiState.value.emailError)
        assertEquals(1, account.registerCalls.size)
    }

    @Test
    fun `AU13 poprawna rejestracja przycina e-mail i nazwe ale nie haslo`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        account.registerResponses.enqueue(ApiResult.Success(JAN))
        submit(vm, email = " jan@example.com ", name = "  Jan K  ", password = "  tajne haslo  ")
        assertEquals(listOf(Triple("jan@example.com", "  tajne haslo  ", "Jan K")), account.registerCalls)
        assertEquals(listOf(AuthEffect.Done(ReturnTarget.Back)), effects)
    }

    @Test
    fun `AU14 porazka rejestracji`() = runTest {
        for (f in listOf(ApiFailure.Http(409, null), ApiFailure.Http(422, null))) {
            val vm = create()
            val effects = collectAll(vm.effects)
            account.registerResponses.enqueue(ApiResult.Failure(f))
            submit(vm)
            assertEquals(t(f), vm.uiState.value.error)
            assertTrue(effects.isEmpty())
        }
    }

    @Test
    fun `AU15 rejestracja z returnTo Upload`() = runTest {
        val vm = create(ReturnTarget.Upload)
        val effects = collectAll(vm.effects)
        account.registerResponses.enqueue(ApiResult.Success(JAN))
        submit(vm)
        assertEquals(listOf(AuthEffect.Done(ReturnTarget.Upload)), effects)
    }
}
