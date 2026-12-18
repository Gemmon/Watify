package app.watify.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.legal.LegalDoc
import app.watify.data.profile.OwnProfile
import app.watify.data.tracks.Change
import app.watify.data.upload.ContentResolverFiles
import app.watify.ui.account.EmailField
import app.watify.ui.account.PasswordField
import app.watify.ui.account.PasswordRules
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.InitialAvatar
import app.watify.ui.common.LinkButton
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatCard
import app.watify.ui.common.codePointLength
import app.watify.ui.menu.BackButton
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    files: ContentResolverFiles,
    onOpenBlocked: () -> Unit,
    onOpenLegal: (LegalDoc) -> Unit,
    onForgotPassword: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Scaffold(
        topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        val profile = state.profile
        if (profile == null) {
            val error = state.error
            if (error != null) ErrorScreen(error, onRetry = viewModel::load, modifier = content) else LoadingBox(content)
            return@Scaffold
        }
        Column(
            content.imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ProfileSection(state, profile, viewModel, files)
            EmailSection(state, profile, viewModel, onForgotPassword)
            PasswordSection(state, profile, viewModel, onForgotPassword)
            Section("Privacy") {
                SecondaryButton(onClick = onOpenBlocked) { Text("Blocked people") }
            }
            ExportSection(state, viewModel)
            Section("About") {
                LegalDoc.entries.forEach { doc -> LinkButton(onClick = { onOpenLegal(doc) }) { Text(doc.title) } }
            }
            DeleteSection(state, profile, viewModel, onForgotPassword)
        }
    }
    if (state.confirmDelete) {
        ConfirmDialog(
            title = "Delete your account?",
            text = "Your profile and everything you posted will be removed. This cannot be undone.",
            confirmLabel = "Delete account",
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::cancelDelete,
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    WatCard {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun StatusText(status: FormStatus) {
    status.error?.let { ErrorMessage(it) }
    status.done?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
}

@Composable
private fun ProfileSection(
    state: SettingsUiState,
    profile: OwnProfile,
    viewModel: SettingsViewModel,
    files: ContentResolverFiles,
) {
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val image = withContext(Dispatchers.IO) { files.describe(uri)?.let(files::open) }
                viewModel.setAvatar(image)
            }
        }
    }
    Section("Profile") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (profile.avatarUrl != null) {
                AsyncImage(
                    model = profile.avatarUrl,
                    contentDescription = "Your avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(CircleShape),
                )
            } else {
                InitialAvatar(profile.displayName, 64.dp)
            }
            Column {
                SecondaryButton(
                    onClick = { picker.launch(SettingsViewModel.IMAGE_TYPES.toTypedArray()) },
                    enabled = !state.avatarStatus.isBusy,
                ) { Text(if (state.avatarStatus.isBusy) "Saving…" else "Choose avatar") }
                if (profile.avatarUrl != null) {
                    LinkButton(onClick = viewModel::clearAvatar, enabled = !state.avatarStatus.isBusy) { Text("Remove avatar") }
                }
            }
        }
        Text(
            "JPEG, PNG or WebP, up to 5 MB",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StatusText(state.avatarStatus)
        val enabled = !state.profileStatus.isBusy
        OutlinedTextField(
            value = state.displayName,
            onValueChange = viewModel::onDisplayNameChange,
            label = { Text("Display name") },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.bio,
            onValueChange = viewModel::onBioChange,
            label = { Text("Bio") },
            minLines = 3,
            enabled = enabled,
            isError = state.bio.codePointLength() > BIO_MAX,
            supportingText = { Text("${state.bio.codePointLength()}/$BIO_MAX") },
            modifier = Modifier.fillMaxWidth(),
        )
        StatusText(state.profileStatus)
        ActionButton(onClick = viewModel::saveProfile, enabled = enabled) { Text(if (enabled) "Save profile" else "Saving…") }
    }
}

/** An account made with Google has no password to confirm with. */
@Composable
private fun NeedsPassword(onForgotPassword: () -> Unit) {
    Text("Your account has no password yet. Set one first with “Forgot password”.")
    LinkButton(onClick = onForgotPassword) { Text("Forgot password") }
}

@Composable
private fun EmailSection(
    state: SettingsUiState,
    profile: OwnProfile,
    viewModel: SettingsViewModel,
    onForgotPassword: () -> Unit,
) = Section("Email address") {
    Text("Your address is ${profile.email}.")
    if (!profile.hasPassword) {
        NeedsPassword(onForgotPassword)
        return@Section
    }
    val enabled = !state.emailStatus.isBusy
    EmailField(state.newEmail, viewModel::onNewEmailChange, null, enabled, label = "New email address")
    PasswordField(
        value = state.emailPassword,
        onValueChange = viewModel::onEmailPasswordChange,
        error = null,
        enabled = enabled,
        onDone = viewModel::changeEmail,
        label = "Password to confirm the change",
    )
    StatusText(state.emailStatus)
    ActionButton(onClick = viewModel::changeEmail, enabled = enabled) { Text(if (enabled) "Change email" else "Sending…") }
}

@Composable
private fun PasswordSection(
    state: SettingsUiState,
    profile: OwnProfile,
    viewModel: SettingsViewModel,
    onForgotPassword: () -> Unit,
) = Section("Password") {
    if (!profile.hasPassword) {
        NeedsPassword(onForgotPassword)
        return@Section
    }
    val enabled = !state.passwordStatus.isBusy
    PasswordField(
        value = state.currentPassword,
        onValueChange = viewModel::onCurrentPasswordChange,
        error = null,
        enabled = enabled,
        onDone = {},
        label = "Current password",
    )
    PasswordField(
        value = state.newPassword,
        onValueChange = viewModel::onNewPasswordChange,
        error = null,
        enabled = enabled,
        onDone = viewModel::changePassword,
        label = "New password",
    )
    PasswordRules(state.newPassword)
    StatusText(state.passwordStatus)
    ActionButton(onClick = viewModel::changePassword, enabled = enabled) { Text(if (enabled) "Change password" else "Saving…") }
}

@Composable
private fun ExportSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    val resolver = LocalContext.current.contentResolver
    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) viewModel.export { resolver.openOutputStream(uri, "wt") }
    }
    Section("Your data") {
        Text("Save a copy of everything Watify keeps about you as a JSON file.")
        StatusText(state.exportStatus)
        SecondaryButton(onClick = { creator.launch("watify-export.json") }, enabled = !state.exportStatus.isBusy) {
            Text(if (state.exportStatus.isBusy) "Saving…" else "Export my data")
        }
    }
}

@Composable
private fun DeleteSection(
    state: SettingsUiState,
    profile: OwnProfile,
    viewModel: SettingsViewModel,
    onForgotPassword: () -> Unit,
) = Section("Delete account") {
    Text("Deleting your account removes your profile and everything you posted.")
    if (!profile.hasPassword) {
        NeedsPassword(onForgotPassword)
        return@Section
    }
    val enabled = !state.deleteStatus.isBusy
    PasswordField(
        value = state.deletePassword,
        onValueChange = viewModel::onDeletePasswordChange,
        error = null,
        enabled = enabled,
        onDone = viewModel::requestDelete,
        label = "Password to confirm deleting",
    )
    StatusText(state.deleteStatus)
    SecondaryButton(
        onClick = viewModel::requestDelete,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) { Text(if (enabled) "Delete account" else "Deleting…") }
}
