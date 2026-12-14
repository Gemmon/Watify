package app.watify.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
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
    data class Done(val returnTo: ReturnTarget) : AuthEffect
}

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val emailError: String? = null,
    val passwordError: String? = null,
    val error: String? = null,
    val isSubmitting: Boolean = false,
)

data class RegisterUiState(
    val email: String = "",
    val displayName: String = "",
    val password: String = "",
    val emailError: String? = null,
    val displayNameError: String? = null,
    val passwordError: String? = null,
    val error: String? = null,
    val isSubmitting: Boolean = false,
)

/** Logowanie — AU w docs/mobile-spec.md. */
class LoginViewModel(
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val returnTo: ReturnTarget,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private val _effects = Channel<AuthEffect>(Channel.BUFFERED)
    val effects: Flow<AuthEffect> = _effects.receiveAsFlow()

    // Błędy pól pokazujemy dopiero po pierwszym submit(), potem na żywo.
    private var submitted = false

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
            // E-mail bez białych znaków na brzegach, hasło bez zmian.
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

    private fun edit(change: (LoginUiState) -> LoginUiState) {
        _uiState.update { change(it).copy(error = null).withFieldErrors() }
    }

    private fun LoginUiState.withFieldErrors(): LoginUiState = if (!submitted) this else copy(
        emailError = AuthValidation.validateEmail(email),
        passwordError = AuthValidation.validateLoginPassword(password),
    )
}

/** Rejestracja — AU w docs/mobile-spec.md. */
class RegisterViewModel(
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val returnTo: ReturnTarget,
) : ViewModel() {
    private val _uiState = MutableStateFlow(RegisterUiState())
    val uiState: StateFlow<RegisterUiState> = _uiState.asStateFlow()

    private val _effects = Channel<AuthEffect>(Channel.BUFFERED)
    val effects: Flow<AuthEffect> = _effects.receiveAsFlow()

    // Błędy pól pokazujemy dopiero po pierwszym submit(), potem na żywo.
    private var submitted = false

    fun onEmailChange(v: String) = edit { it.copy(email = v) }

    fun onDisplayNameChange(v: String) = edit { it.copy(displayName = v) }

    fun onPasswordChange(v: String) = edit { it.copy(password = v) }

    fun submit() {
        val state = _uiState.value
        if (state.isSubmitting) return
        submitted = true
        val checked = state.withFieldErrors()
        if (checked.emailError != null || checked.displayNameError != null || checked.passwordError != null) {
            _uiState.value = checked
            return
        }
        _uiState.value = checked.copy(error = null, isSubmitting = true)
        viewModelScope.launch {
            // E-mail i nazwa bez białych znaków na brzegach, hasło bez zmian.
            val result = account.register(state.email.trim(), state.password, state.displayName.trim())
            when (result) {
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

    private fun edit(change: (RegisterUiState) -> RegisterUiState) {
        _uiState.update { change(it).copy(error = null).withFieldErrors() }
    }

    private fun RegisterUiState.withFieldErrors(): RegisterUiState = if (!submitted) this else copy(
        emailError = AuthValidation.validateEmail(email),
        displayNameError = AuthValidation.validateDisplayName(displayName),
        passwordError = AuthValidation.validateNewPassword(password),
    )
}

/** Stan sesji dla całej aplikacji + wylogowanie (AU16–AU17). */
class AccountViewModel(private val account: AccountRepository) : ViewModel() {
    val session: StateFlow<SessionState> = account.session

    private val _isLoggingOut = MutableStateFlow(false)
    val isLoggingOut: StateFlow<Boolean> = _isLoggingOut.asStateFlow()

    fun logout() {
        if (_isLoggingOut.value) return
        _isLoggingOut.value = true
        viewModelScope.launch {
            try {
                account.logout()
            } finally {
                _isLoggingOut.value = false
            }
        }
    }
}
