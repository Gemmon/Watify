package app.watify.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.error.problemType
import app.watify.data.account.AccountRepository
import app.watify.data.account.GoogleIdTokenResult
import app.watify.data.account.GoogleIdTokens
import app.watify.data.account.SessionState
import app.watify.ui.navigation.ReturnTarget
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AuthEffect {
    /** [needsTerms]: a new Google account has accepted no terms yet, so the terms step follows at once (S16). */
    data class Done(val returnTo: ReturnTarget, val needsTerms: Boolean = false) : AuthEffect
}

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val emailError: String? = null,
    val passwordError: String? = null,
    val error: String? = null,
    val isSubmitting: Boolean = false,
    /** Credential Manager's server client id; null hides "Continue with Google" (S16). */
    val googleClientId: String? = null,
)

class LoginViewModel(
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val returnTo: ReturnTarget,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private val _effects = Channel<AuthEffect>(Channel.BUFFERED)
    val effects: Flow<AuthEffect> = _effects.receiveAsFlow()

    // Field errors show after the first submit, and follow the typing from then on.
    private var submitted = false

    init {
        // Without an answer the button stays hidden: email and password still work.
        viewModelScope.launch {
            val clientId = account.googleServerClientId()
            if (clientId is ApiResult.Success) _uiState.update { it.copy(googleClientId = clientId.value) }
        }
    }

    fun onEmailChange(v: String) = edit { it.copy(email = v) }
    fun onPasswordChange(v: String) = edit { it.copy(password = v) }

    fun submit() {
        val state = _uiState.value
        if (state.isSubmitting) return
        submitted = true
        val checked = state.withFieldErrors()
        if (checked.emailError != null || checked.passwordError != null) {
            _uiState.value = checked
            return
        }
        _uiState.value = checked.copy(error = null, isSubmitting = true)
        viewModelScope.launch {
            when (val result = account.login(state.email.trim(), state.password)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSubmitting = false) }
                    _effects.send(AuthEffect.Done(returnTo))
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSubmitting = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    /** "Continue with Google": [tokens] opens the account picker (S16). */
    fun continueWithGoogle(tokens: GoogleIdTokens) {
        val state = _uiState.value
        val clientId = state.googleClientId
        if (state.isSubmitting || clientId == null) return
        _uiState.value = state.copy(error = null, isSubmitting = true)
        viewModelScope.launch {
            val idToken = when (val result = tokens.request(clientId)) {
                is GoogleIdTokenResult.Token -> result.idToken
                GoogleIdTokenResult.Cancelled -> {
                    _uiState.update { it.copy(isSubmitting = false) }
                    return@launch
                }
                GoogleIdTokenResult.Failed -> {
                    _uiState.update {
                        it.copy(isSubmitting = false, error = translator.string(R.string.login_google_failed))
                    }
                    return@launch
                }
            }
            when (val result = account.loginWithGoogle(idToken)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSubmitting = false) }
                    _effects.send(AuthEffect.Done(returnTo, needsTerms = !result.value.termsAccepted))
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSubmitting = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun edit(change: (LoginUiState) -> LoginUiState) {
        _uiState.update { change(it).copy(error = null).withFieldErrors() }
    }

    private fun LoginUiState.withFieldErrors(): LoginUiState = if (!submitted) this else copy(
        emailError = AuthValidation.validateEmail(email)?.resolve(translator),
        passwordError = AuthValidation.validateLoginPassword(password)?.resolve(translator),
    )
}

data class RegisterUiState(
    val email: String = "",
    val displayName: String = "",
    val password: String = "",
    val acceptedTerms: Boolean = false,
    /** The version the user accepts; null until it is read. */
    val termsVersion: String? = null,
    /** The version could not be read, so nobody can sign up right now. */
    val termsError: String? = null,
    val emailError: String? = null,
    val displayNameError: String? = null,
    val passwordError: String? = null,
    val error: String? = null,
    val isSubmitting: Boolean = false,
    /** Set when the API took the request: the screen says "Check your email" (S12). */
    val sentTo: String? = null,
) {
    val canSubmit: Boolean get() = !isSubmitting && acceptedTerms && termsVersion != null
}

/** Sign-up: S12 in docs/mobile/android-contract.md. */
class RegisterViewModel(
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(RegisterUiState())
    val uiState: StateFlow<RegisterUiState> = _uiState.asStateFlow()

    private var submitted = false

    init {
        loadTerms()
    }

    fun onEmailChange(v: String) = edit { it.copy(email = v) }
    fun onDisplayNameChange(v: String) = edit { it.copy(displayName = v) }
    fun onPasswordChange(v: String) = edit { it.copy(password = v) }
    fun onTermsChange(accepted: Boolean) = edit { it.copy(acceptedTerms = accepted) }

    fun loadTerms() {
        _uiState.update { it.copy(termsError = null) }
        viewModelScope.launch {
            when (val result = account.currentTermsVersion()) {
                is ApiResult.Success -> _uiState.update { it.copy(termsVersion = result.value) }
                is ApiResult.Failure -> _uiState.update { it.copy(termsError = translator.translate(result.failure)) }
            }
        }
    }

    fun submit() {
        val state = _uiState.value
        val version = state.termsVersion
        if (!state.canSubmit || version == null) return
        submitted = true
        val checked = state.withFieldErrors()
        if (checked.emailError != null || checked.displayNameError != null || checked.passwordError != null) {
            _uiState.value = checked
            return
        }
        _uiState.value = checked.copy(error = null, isSubmitting = true)
        viewModelScope.launch {
            val email = state.email.trim()
            when (val result = account.register(email, state.password, state.displayName.trim(), version)) {
                is ApiResult.Success -> _uiState.update { it.copy(isSubmitting = false, sentTo = email, password = "") }
                is ApiResult.Failure -> {
                    val outdated = result.failure.problemType() == "terms-outdated"
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            error = translator.translate(result.failure),
                            // The user has to accept the new text, not the one already ticked.
                            acceptedTerms = it.acceptedTerms && !outdated,
                            termsVersion = if (outdated) null else it.termsVersion,
                        )
                    }
                    if (outdated) loadTerms()
                }
            }
        }
    }

    private fun edit(change: (RegisterUiState) -> RegisterUiState) {
        _uiState.update { change(it).copy(error = null).withFieldErrors() }
    }

    private fun RegisterUiState.withFieldErrors(): RegisterUiState = if (!submitted) this else copy(
        emailError = AuthValidation.validateEmail(email)?.resolve(translator),
        displayNameError = AuthValidation.validateDisplayName(displayName)?.resolve(translator),
        passwordError = AuthValidation.validateNewPassword(password)?.resolve(translator),
    )
}

data class ForgotPasswordUiState(
    val email: String = "",
    val emailError: String? = null,
    val error: String? = null,
    val isSubmitting: Boolean = false,
    val sentTo: String? = null,
)

/** Asks for a reset link; the link opens the web app. */
class ForgotPasswordViewModel(
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ForgotPasswordUiState())
    val uiState: StateFlow<ForgotPasswordUiState> = _uiState.asStateFlow()

    fun onEmailChange(v: String) = _uiState.update { it.copy(email = v, emailError = null, error = null) }

    fun submit() {
        val state = _uiState.value
        if (state.isSubmitting) return
        val emailError = AuthValidation.validateEmail(state.email)?.resolve(translator)
        if (emailError != null) {
            _uiState.update { it.copy(emailError = emailError) }
            return
        }
        val email = state.email.trim()
        _uiState.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            val result = account.forgotPassword(email)
            _uiState.update {
                when (result) {
                    is ApiResult.Success -> it.copy(isSubmitting = false, sentTo = email)
                    is ApiResult.Failure -> it.copy(isSubmitting = false, error = translator.translate(result.failure))
                }
            }
        }
    }
}

/** The session for the whole app, and logging out. */
class AccountViewModel(
    private val account: AccountRepository,
    /** Runs before the tokens go, for example to send waiting listen events (E7). */
    private val beforeLogout: suspend () -> Unit = {},
) : ViewModel() {
    val session: StateFlow<SessionState> = account.session

    private val _isLoggingOut = MutableStateFlow(false)
    val isLoggingOut: StateFlow<Boolean> = _isLoggingOut.asStateFlow()

    fun logout() {
        if (_isLoggingOut.value) return
        _isLoggingOut.value = true
        viewModelScope.launch {
            try {
                beforeLogout()
                account.logout()
            } finally {
                _isLoggingOut.value = false
            }
        }
    }
}
