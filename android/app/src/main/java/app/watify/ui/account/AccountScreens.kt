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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.account.CredentialManagerGoogleIdTokens
import app.watify.data.legal.LegalDoc
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.menu.BackButton
import kotlinx.coroutines.flow.Flow

/** Logging in; the Done effect goes to [onDone]. */
@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    onDone: (AuthEffect.Done) -> Unit,
    onRegister: () -> Unit,
    onForgotPassword: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CollectAuthEffects(viewModel.effects, onDone)
    val enabled = !state.isSubmitting
    // Credential Manager shows Google's account picker over the activity, so it needs the activity's context.
    val context = LocalContext.current
    val googleIdTokens = remember(context) { CredentialManagerGoogleIdTokens(context) }

    AuthScaffold(title = stringResource(R.string.login_title), onBack = onBack) {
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
            Text(if (state.isSubmitting) stringResource(R.string.login_submitting) else stringResource(R.string.login_title))
        }
        if (state.googleClientId != null) {
            SecondaryButton(
                onClick = { viewModel.continueWithGoogle(googleIdTokens) },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.login_continue_with_google))
            }
        }
        LinkButton(onClick = onForgotPassword, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.login_forgot_password))
        }
        LinkButton(onClick = onRegister, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.login_signup_prompt))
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
        AuthScaffold(title = stringResource(R.string.account_check_email), onBack = onBack) {
            Text(
                stringResource(R.string.register_email_sent, sentTo),
            )
            Text(
                stringResource(R.string.register_check_spam),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ActionButton(onClick = onLogin, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.login_title)) }
        }
        return
    }

    AuthScaffold(title = stringResource(R.string.register_title), onBack = onBack) {
        EmailField(state.email, viewModel::onEmailChange, state.emailError, enabled)
        OutlinedTextField(
            value = state.displayName,
            onValueChange = viewModel::onDisplayNameChange,
            label = { Text(stringResource(R.string.account_display_name)) },
            isError = state.displayNameError != null,
            supportingText = { Text(state.displayNameError ?: stringResource(R.string.register_display_name_hint)) },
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
            Text(
                state.termsVersion?.let { stringResource(R.string.register_accept_version, it) }
                    ?: stringResource(R.string.register_accept_terms),
            )
        }
        Row {
            LinkButton(onClick = { onOpenLegal(LegalDoc.Terms) }) { Text(stringResource(R.string.account_terms_of_use)) }
            LinkButton(onClick = { onOpenLegal(LegalDoc.Privacy) }) { Text(stringResource(R.string.account_privacy_policy)) }
        }
        state.termsError?.let {
            ErrorMessage(stringResource(R.string.register_terms_error, it))
            SecondaryButton(onClick = viewModel::loadTerms) { Text(stringResource(R.string.common_retry)) }
        }
        state.error?.let { ErrorMessage(it) }
        ActionButton(onClick = viewModel::submit, enabled = state.canSubmit, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.isSubmitting) stringResource(R.string.register_submitting) else stringResource(R.string.register_title))
        }
        LinkButton(onClick = onLogin, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.register_login_prompt))
        }
    }
}

/** Asks for a link to set a new password; the link opens the web app. */
@Composable
fun ForgotPasswordScreen(viewModel: ForgotPasswordViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sentTo = state.sentTo
    AuthScaffold(title = if (sentTo == null) stringResource(R.string.forgot_password_title) else stringResource(R.string.account_check_email), onBack = onBack) {
        if (sentTo != null) {
            Text(stringResource(R.string.forgot_password_sent, sentTo))
            ActionButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.forgot_password_back)) }
        } else {
            Text(stringResource(R.string.forgot_password_instructions))
            EmailField(state.email, viewModel::onEmailChange, state.emailError, !state.isSubmitting)
            state.error?.let { ErrorMessage(it) }
            ActionButton(onClick = viewModel::submit, enabled = !state.isSubmitting, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.isSubmitting) stringResource(R.string.common_sending) else stringResource(R.string.forgot_password_send))
            }
        }
    }
}

/** The rules for a new password, ticked off while typing. */
@Composable
internal fun PasswordRules(password: String) {
    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
        AuthValidation.passwordRules(password).forEach { rule ->
            val label = stringResource(rule.label.id, *rule.label.arguments.toTypedArray())
            val description = if (rule.isMet) stringResource(R.string.account_password_rule_met, label)
            else stringResource(R.string.account_password_rule_unmet, label)
            Text(
                (if (rule.isMet) "✓ " else "• ") + label,
                style = MaterialTheme.typography.bodySmall,
                color = if (rule.isMet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics {
                    contentDescription = description
                },
            )
        }
    }
}

@Composable
private fun CollectAuthEffects(effects: Flow<AuthEffect>, onDone: (AuthEffect.Done) -> Unit) {
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(effects) {
        effects.collect { effect ->
            when (effect) {
                is AuthEffect.Done -> currentOnDone(effect)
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
    label: String = stringResource(R.string.account_email),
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
    label: String = stringResource(R.string.account_password),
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
            LinkButton(onClick = { visible = !visible }) { Text(if (visible) stringResource(R.string.account_hide) else stringResource(R.string.account_show)) }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth(),
    )
}
