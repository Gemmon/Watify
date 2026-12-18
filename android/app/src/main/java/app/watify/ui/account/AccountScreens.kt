package app.watify.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.legal.LegalDoc
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.RETRY
import app.watify.ui.common.SecondaryButton
import app.watify.ui.menu.BackButton
import app.watify.ui.navigation.ReturnTarget
import kotlinx.coroutines.flow.Flow

/** Logging in; the Done effect goes to [onDone]. */
@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    onDone: (ReturnTarget) -> Unit,
    onRegister: () -> Unit,
    onForgotPassword: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CollectAuthEffects(viewModel.effects, onDone)
    val enabled = !state.isSubmitting

    AuthScaffold(title = "Log in", onBack = onBack) {
        EmailField(state.email, viewModel::onEmailChange, state.emailError, enabled)
        PasswordField(
            value = state.password,
            onValueChange = viewModel::onPasswordChange,
            error = state.passwordError,
            enabled = enabled,
            onDone = viewModel::submit,
        )
        state.error?.let { ErrorMessage(it) }
        ActionButton(onClick = viewModel::submit, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.isSubmitting) "Logging in…" else "Log in")
        }
        LinkButton(onClick = onForgotPassword, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Forgot password?")
        }
        LinkButton(onClick = onRegister, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("No account yet? Create one")
        }
    }
}

/** Signing up; once the request is accepted the form gives way to "Check your email". */
@Composable
fun RegisterScreen(
    viewModel: RegisterViewModel,
    onLogin: () -> Unit,
    onOpenLegal: (LegalDoc) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val enabled = !state.isSubmitting

    val sentTo = state.sentTo
    if (sentTo != null) {
        AuthScaffold(title = "Check your email", onBack = onBack) {
            Text(
                "If $sentTo can be used, an email with a link to confirm it is on its way. " +
                    "Open the link, then come back and log in.",
            )
            Text(
                "Nothing arrived? Look in your spam folder.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ActionButton(onClick = onLogin, modifier = Modifier.fillMaxWidth()) { Text("Log in") }
        }
        return
    }

    AuthScaffold(title = "Create account", onBack = onBack) {
        EmailField(state.email, viewModel::onEmailChange, state.emailError, enabled)
        OutlinedTextField(
            value = state.displayName,
            onValueChange = viewModel::onDisplayNameChange,
            label = { Text("Display name") },
            isError = state.displayNameError != null,
            supportingText = { Text(state.displayNameError ?: "Everyone can see it") },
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
        )
        PasswordRules(state.password)
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = state.acceptedTerms,
                    enabled = enabled && state.termsVersion != null,
                    role = Role.Checkbox,
                    onValueChange = viewModel::onTermsChange,
                )
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(checked = state.acceptedTerms, onCheckedChange = null, enabled = enabled && state.termsVersion != null)
            Text("I accept the terms of use" + (state.termsVersion?.let { " (version $it)" } ?: ""))
        }
        Row {
            LinkButton(onClick = { onOpenLegal(LegalDoc.Terms) }) { Text("Terms of use") }
            LinkButton(onClick = { onOpenLegal(LegalDoc.Privacy) }) { Text("Privacy policy") }
        }
        state.termsError?.let {
            ErrorMessage("The terms could not be loaded, so signing up has to wait. $it")
            SecondaryButton(onClick = viewModel::loadTerms) { Text(RETRY) }
        }
        state.error?.let { ErrorMessage(it) }
        ActionButton(onClick = viewModel::submit, enabled = state.canSubmit, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.isSubmitting) "Creating…" else "Create account")
        }
        LinkButton(onClick = onLogin, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Already have an account? Log in")
        }
    }
}

/** Asks for a link to set a new password; the link opens the web app. */
@Composable
fun ForgotPasswordScreen(viewModel: ForgotPasswordViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sentTo = state.sentTo
    AuthScaffold(title = if (sentTo == null) "Forgot password" else "Check your email", onBack = onBack) {
        if (sentTo != null) {
            Text("If $sentTo has an account, a link to set a new password is on its way. Open it, then log in here.")
            ActionButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to login") }
        } else {
            Text("Enter the address of your account and we will send you a link to set a new password.")
            EmailField(state.email, viewModel::onEmailChange, state.emailError, !state.isSubmitting)
            state.error?.let { ErrorMessage(it) }
            ActionButton(onClick = viewModel::submit, enabled = !state.isSubmitting, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.isSubmitting) "Sending…" else "Send the link")
            }
        }
    }
}

/** The rules for a new password, ticked off while typing. */
@Composable
internal fun PasswordRules(password: String) {
    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
        AuthValidation.passwordRules(password).forEach { rule ->
            Text(
                (if (rule.isMet) "✓ " else "• ") + rule.label,
                style = MaterialTheme.typography.bodySmall,
                color = if (rule.isMet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics {
                    contentDescription = rule.label + if (rule.isMet) ": met" else ": not met yet"
                },
            )
        }
    }
}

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
internal fun AuthScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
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
internal fun EmailField(
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    enabled: Boolean,
    label: String = "Email",
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    enabled: Boolean,
    onDone: () -> Unit,
    label: String = "Password",
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = when {
            error != null -> { { Text(error) } }
            else -> null
        },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            LinkButton(onClick = { visible = !visible }) { Text(if (visible) "Hide" else "Show") }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth(),
    )
}
