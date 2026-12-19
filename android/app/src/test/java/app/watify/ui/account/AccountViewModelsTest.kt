package app.watify.ui.account

import app.watify.R
import app.watify.core.ApiFailure
import app.watify.data.account.GoogleIdTokenResult
import app.watify.data.account.SessionState
import app.watify.ui.navigation.ReturnTarget
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.JAN
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.problem
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import app.watify.ui.testing.testString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val GOOD_PASSWORD = "Abcdefg1!"

class LoginViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val account = FakeAccountRepository()

    private fun TestScope.vm(returnTo: ReturnTarget = ReturnTarget.Back) =
        LoginViewModel(account, FakeErrorTranslator(), returnTo).also { collectAll(it.uiState) }

    private fun LoginViewModel.fill(email: String = "jan@example.com", password: String = "pw") {
        onEmailChange(email)
        onPasswordChange(password)
    }

    @Test
    fun `logging in returns to where the user came from`() = runTest {
        account.loginResponses.succeed(JAN)
        val vm = vm(ReturnTarget.Upload)
        val effects = collectAll(vm.effects)
        vm.fill()
        vm.submit()
        assertEquals(listOf("jan@example.com" to "pw"), account.loginCalls)
        assertEquals(listOf<AuthEffect>(AuthEffect.Done(ReturnTarget.Upload)), effects)
    }

    @Test
    fun `an empty form is not sent`() = runTest {
        val vm = vm()
        vm.submit()
        assertNotNull(vm.uiState.value.emailError)
        assertNotNull(vm.uiState.value.passwordError)
        assertEquals(0, account.loginCalls.size)
    }

    @Test
    fun `a refused login shows why and stays`() = runTest {
        val failure = problem(403, "email-not-verified")
        account.loginResponses.fail(failure)
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.fill()
        vm.submit()
        assertEquals(t(failure), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSubmitting)
        assertEquals("jan@example.com", vm.uiState.value.email)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `a second tap while logging in sends nothing`() = runTest {
        val vm = vm()
        vm.fill()
        vm.submit()
        assertTrue(vm.uiState.value.isSubmitting)
        vm.submit()
        assertEquals(1, account.loginCalls.size)
    }

    private fun TestScope.googleVm(returnTo: ReturnTarget = ReturnTarget.Back): LoginViewModel {
        account.googleClientIdResponses.succeed("web-client-id")
        return vm(returnTo)
    }

    @Test
    fun `the Google button shows only when the server offers Google sign-in`() = runTest {
        account.googleClientIdResponses.succeed(null)
        assertNull(vm().uiState.value.googleClientId)
        assertEquals("web-client-id", googleVm().uiState.value.googleClientId)
    }

    @Test
    fun `no answer about Google keeps the button hidden and email login working`() = runTest {
        account.googleClientIdResponses.fail()
        val vm = vm()
        assertNull(vm.uiState.value.googleClientId)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `Google sign-in asks for a token for the server client id and signs in with it`() = runTest {
        account.googleLoginResponses.succeed(JAN)
        val vm = googleVm(ReturnTarget.Upload)
        val effects = collectAll(vm.effects)
        val asked = mutableListOf<String>()
        vm.continueWithGoogle { clientId -> asked += clientId; GoogleIdTokenResult.Token("id-token") }
        assertEquals(listOf("web-client-id"), asked)
        assertEquals(listOf("id-token"), account.googleLoginCalls)
        assertEquals(listOf<AuthEffect>(AuthEffect.Done(ReturnTarget.Upload, needsTerms = false)), effects)
        assertFalse(vm.uiState.value.isSubmitting)
    }

    @Test
    fun `a new Google account goes on to the terms`() = runTest {
        account.googleLoginResponses.succeed(JAN.copy(termsAccepted = false))
        val vm = googleVm()
        val effects = collectAll(vm.effects)
        vm.continueWithGoogle { GoogleIdTokenResult.Token("id-token") }
        assertEquals(listOf<AuthEffect>(AuthEffect.Done(ReturnTarget.Back, needsTerms = true)), effects)
    }

    @Test
    fun `closing the account picker shows nothing`() = runTest {
        val vm = googleVm()
        val effects = collectAll(vm.effects)
        vm.continueWithGoogle { GoogleIdTokenResult.Cancelled }
        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSubmitting)
        assertTrue(account.googleLoginCalls.isEmpty())
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `a Credential Manager failure shows a generic message`() = runTest {
        val vm = googleVm()
        vm.continueWithGoogle { GoogleIdTokenResult.Failed }
        assertEquals(testString(R.string.login_google_failed), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSubmitting)
        assertTrue(account.googleLoginCalls.isEmpty())
    }

    @Test
    fun `a token the API refuses shows why and stays`() = runTest {
        val failure = problem(401, "google-token-invalid")
        account.googleLoginResponses.fail(failure)
        val vm = googleVm()
        val effects = collectAll(vm.effects)
        vm.continueWithGoogle { GoogleIdTokenResult.Token("id-token") }
        assertEquals(t(failure), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSubmitting)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `a second Google tap while signing in asks for nothing`() = runTest {
        val vm = googleVm()
        var asked = 0
        val gate = CompletableDeferred<GoogleIdTokenResult>()
        vm.continueWithGoogle { asked++; gate.await() }
        vm.continueWithGoogle { asked++; gate.await() }
        assertEquals(1, asked)
        assertTrue(vm.uiState.value.isSubmitting)
    }
}

class RegisterViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val account = FakeAccountRepository()

    private fun TestScope.vm() = RegisterViewModel(account, FakeErrorTranslator()).also {
        collectAll(it.uiState)
        // The screen may have to ask for the terms, or the view model does it by itself.
        if (account.termsVersionCount == 0) it.loadTerms()
    }

    private fun RegisterViewModel.fill(
        email: String = "jan@example.com",
        name: String = "Jan",
        password: String = GOOD_PASSWORD,
        terms: Boolean = true,
    ) {
        onEmailChange(email)
        onDisplayNameChange(name)
        onPasswordChange(password)
        onTermsChange(terms)
    }

    @Test
    fun `signing up sends the terms version the user accepted`() = runTest {
        account.termsVersionResponses.succeed("2026-10")
        account.registerResponses.succeed(Unit)
        val vm = vm()
        assertEquals("2026-10", vm.uiState.value.termsVersion)
        vm.fill()
        assertTrue(vm.uiState.value.canSubmit)
        vm.submit()
        assertEquals(
            listOf(FakeAccountRepository.RegisterCall("jan@example.com", GOOD_PASSWORD, "Jan", "2026-10")),
            account.registerCalls,
        )
    }

    @Test
    fun `after signing up the user checks the email and is not signed in`() = runTest {
        account.termsVersionResponses.succeed("v1")
        account.registerResponses.succeed(Unit)
        val vm = vm()
        vm.fill()
        vm.submit()
        assertEquals("jan@example.com", vm.uiState.value.sentTo)
        assertEquals(SessionState.Guest, account.session.value)
        assertEquals(0, account.loginCalls.size)
    }

    @Test
    fun `nobody signs up without accepting the terms`() = runTest {
        account.termsVersionResponses.succeed("v1")
        val vm = vm()
        vm.fill(terms = false)
        assertFalse(vm.uiState.value.canSubmit)
        vm.submit()
        assertEquals(0, account.registerCalls.size)
    }

    @Test
    fun `without the terms version nobody can sign up until it is read`() = runTest {
        account.termsVersionResponses.fail()
        account.termsVersionResponses.succeed("v1")
        val vm = vm()
        vm.fill()
        assertNotNull(vm.uiState.value.termsError)
        assertFalse(vm.uiState.value.canSubmit)
        vm.submit()
        assertEquals(0, account.registerCalls.size)
        vm.loadTerms()
        assertNull(vm.uiState.value.termsError)
        assertEquals("v1", vm.uiState.value.termsVersion)
    }

    @Test
    fun `wrong fields are marked and not sent`() = runTest {
        account.termsVersionResponses.succeed("v1")
        val vm = vm()
        vm.fill(email = "jan", name = "x".repeat(51), password = "weak")
        vm.submit()
        val state = vm.uiState.value
        assertNotNull(state.emailError)
        assertNotNull(state.displayNameError)
        assertNotNull(state.passwordError)
        assertEquals(0, account.registerCalls.size)
    }

    @Test
    fun `a refused sign-up shows why`() = runTest {
        account.termsVersionResponses.succeed("v1")
        account.registerResponses.fail()
        val vm = vm()
        vm.fill()
        vm.submit()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertNull(vm.uiState.value.sentTo)
        assertFalse(vm.uiState.value.isSubmitting)
    }
}

class ForgotPasswordViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val account = FakeAccountRepository()

    private fun TestScope.vm() = ForgotPasswordViewModel(account, FakeErrorTranslator()).also { collectAll(it.uiState) }

    @Test
    fun `the link goes to the typed address`() = runTest {
        account.forgotPasswordResponses.succeed(Unit)
        val vm = vm()
        vm.onEmailChange("jan@example.com")
        vm.submit()
        assertEquals(listOf("jan@example.com"), account.forgotPasswordCalls)
        assertEquals("jan@example.com", vm.uiState.value.sentTo)
    }

    @Test
    fun `a wrong address is not sent`() = runTest {
        val vm = vm()
        vm.onEmailChange("jan")
        vm.submit()
        assertNotNull(vm.uiState.value.emailError)
        assertEquals(0, account.forgotPasswordCalls.size)
    }

    @Test
    fun `a failure is shown and nothing counts as sent`() = runTest {
        account.forgotPasswordResponses.fail()
        val vm = vm()
        vm.onEmailChange("jan@example.com")
        vm.submit()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertNull(vm.uiState.value.sentTo)
        assertFalse(vm.uiState.value.isSubmitting)
    }
}

class TermsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN.copy(termsAccepted = false)))

    private fun TestScope.vm() = TermsViewModel(account, FakeErrorTranslator()).also { collectAll(it.uiState) }

    @Test
    fun `accepting sends the current version`() = runTest {
        // Two answers: the version may be read when the dialog opens, when the user accepts, or both.
        repeat(2) { account.termsVersionResponses.succeed("v2") }
        account.acceptTermsResponses.succeed(Unit)
        val vm = vm()
        vm.start()
        assertEquals(0, account.acceptTermsCalls.size)
        vm.accept()
        assertEquals(listOf("v2"), account.acceptTermsCalls)
        assertTrue(vm.uiState.value.isAccepted)
    }

    @Test
    fun `without the version nothing is accepted`() = runTest {
        repeat(2) { account.termsVersionResponses.fail() }
        val vm = vm()
        vm.start()
        vm.accept()
        assertEquals(0, account.acceptTermsCalls.size)
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isAccepted)
    }

    @Test
    fun `a failed acceptance is shown and can be repeated`() = runTest {
        repeat(3) { account.termsVersionResponses.succeed("v2") }
        account.acceptTermsResponses.fail()
        account.acceptTermsResponses.succeed(Unit)
        val vm = vm()
        vm.start()
        vm.accept()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isAccepted)
        assertFalse(vm.uiState.value.isSending)
        vm.accept()
        assertTrue(vm.uiState.value.isAccepted)
    }
}

class AccountViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `waiting work is done before the tokens go`() = runTest {
        val account = FakeAccountRepository(JAN_IN)
        val work = CompletableDeferred<Unit>()
        val vm = AccountViewModel(account, beforeLogout = { work.await() })
        collectAll(vm.isLoggingOut)
        collectAll(vm.session)
        vm.logout()
        assertTrue(vm.isLoggingOut.value)
        assertEquals(0, account.logoutCount)
        work.complete(Unit)
        assertEquals(1, account.logoutCount)
        assertFalse(vm.isLoggingOut.value)
        assertEquals(SessionState.Guest, vm.session.value)
    }

    @Test
    fun `a second tap does not log out twice`() = runTest {
        val account = FakeAccountRepository(JAN_IN).also { it.logoutGate = CompletableDeferred() }
        val vm = AccountViewModel(account)
        collectAll(vm.isLoggingOut)
        vm.logout()
        vm.logout()
        assertEquals(1, account.logoutCount)
    }
}
