package app.watify.ui.account

import app.watify.ui.common.LinkButton
import app.watify.ui.menu.BackButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.ui.common.ErrorMessage
import app.watify.ui.navigation.ReturnTarget
import kotlinx.coroutines.flow.Flow

/** Logowanie; efekt Done przekazuje do [onDone]. */
@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    onDone: (ReturnTarget) -> Unit,
    onRegister: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CollectAuthEffects(viewModel.effects, onDone)
    val enabled = !state.isSubmitting

    AuthScaffold(title = "Zaloguj się", onBack = onBack) {
        EmailField(state.email, viewModel::onEmailChange, state.emailError, enabled)
        PasswordField(
            value = state.password,
            onValueChange = viewModel::onPasswordChange,
            error = state.passwordError,
            enabled = enabled,
            onDone = viewModel::submit,
        )
        state.error?.let { ErrorMessage(it) }
        Button(onClick = viewModel::submit, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.isSubmitting) "Logowanie…" else "Zaloguj")
        }
        LinkButton(onClick = onRegister, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Nie masz konta? Załóż je")
        }
    }
}

/** Rejestracja; efekt Done przekazuje do [onDone]. */
@Composable
fun RegisterScreen(
    viewModel: RegisterViewModel,
    onDone: (ReturnTarget) -> Unit,
    onLogin: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CollectAuthEffects(viewModel.effects, onDone)
    val enabled = !state.isSubmitting

    AuthScaffold(title = "Załóż konto", onBack = onBack) {
        EmailField(state.email, viewModel::onEmailChange, state.emailError, enabled)
        OutlinedTextField(
            value = state.displayName,
            onValueChange = viewModel::onDisplayNameChange,
            label = { Text("Nazwa wyświetlana") },
            isError = state.displayNameError != null,
            supportingText = { Text(state.displayNameError ?: "Widoczna dla innych użytkowników") },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        PasswordField(
            value = state.password,
            onValueChange = viewModel::onPasswordChange,
            error = state.passwordError,
            enabled = enabled,
            onDone = viewModel::submit,
            isNew = true,
        )
        state.error?.let { ErrorMessage(it) }
        Button(onClick = viewModel::submit, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.isSubmitting) "Zakładanie konta…" else "Załóż konto")
        }
        LinkButton(onClick = onLogin, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Masz już konto? Zaloguj się")
        }
    }
}

/** Odbiera efekty jednorazowe i przekazuje cel powrotu. */
@Composable
private fun CollectAuthEffects(effects: Flow<AuthEffect>, onDone: (ReturnTarget) -> Unit) {
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(effects) {
        effects.collect { effect ->
            when (effect) {
                is AuthEffect.Done -> currentOnDone(effect.returnTo)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun EmailField(value: String, onValueChange: (String) -> Unit, error: String?, enabled: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text("E-mail") },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    enabled: Boolean,
    onDone: () -> Unit,
    isNew: Boolean = false,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text("Hasło") },
        isError = error != null,
        supportingText = when {
            error != null -> { { Text(error) } }
            isNew -> { { Text("Co najmniej ${AuthValidation.PASSWORD_MIN} znaków") } }
            else -> null
        },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            LinkButton(onClick = { visible = !visible }) { Text(if (visible) "Ukryj" else "Pokaż") }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth(),
    )
}
