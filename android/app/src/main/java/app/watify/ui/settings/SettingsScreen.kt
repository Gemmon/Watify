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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.BuildConfig
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.settings.AppLanguage
import app.watify.core.settings.applyLanguage
import app.watify.data.legal.LegalDoc
import app.watify.data.profile.OwnProfile
import app.watify.data.tracks.Change
import app.watify.data.upload.ContentResolverFiles
import app.watify.ui.account.EmailField
import app.watify.ui.account.PasswordField
import app.watify.ui.account.PasswordRules
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ChoiceField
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
import app.watify.ui.update.CheckStatus
import app.watify.ui.update.UpdateUiState
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun LanguagePicker(saveLanguage: suspend (String) -> ApiResult<Unit>, translator: ErrorTranslator) {
    val scope = rememberCoroutineScope()
    val locales = ConfigurationCompat.getLocales(LocalConfiguration.current)
    val selected = (0 until locales.size()).firstNotNullOfOrNull { index ->
        AppLanguage.entries.firstOrNull { it.tag == locales[index]?.language }
    } ?: AppLanguage.English
    val names = AppLanguage.entries.map { stringResource(it.nameRes) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    WatCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceField(
                label = stringResource(R.string.settings_language),
                value = names[selected.ordinal],
                options = names,
                onChange = { name ->
                    if (name == null) return@ChoiceField
                    val language = AppLanguage.entries[names.indexOf(name)]
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            when (val result = saveLanguage(language.tag)) {
                                is ApiResult.Success -> applyLanguage(language.tag)
                                is ApiResult.Failure -> error = translator.translate(result.failure)
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                allowNone = false,
            )
            error?.let { ErrorMessage(it) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel?,
    saveLanguage: suspend (String) -> ApiResult<Unit>,
    translator: ErrorTranslator,
    files: ContentResolverFiles,
    onOpenBlocked: () -> Unit,
    onOpenMyReports: () -> Unit,
    onOpenLegal: (LegalDoc) -> Unit,
    onOpenSourceCode: () -> Unit,
    onOpenLicenses: () -> Unit,
    onForgotPassword: () -> Unit,
    update: UpdateUiState,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onBack: () -> Unit,
) {
    val state = viewModel?.let { it.uiState.collectAsStateWithLifecycle().value }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.settings_title)) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        Column(
            content.imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LanguagePicker(saveLanguage, translator)
            if (viewModel != null && state != null) {
                val profile = state.profile
                if (profile == null) {
                    val error = state.error
                    if (error != null) ErrorScreen(error, onRetry = viewModel::load) else LoadingBox()
                } else {
                    ProfileSection(state, profile, viewModel, files)
                    EmailSection(state, profile, viewModel, onForgotPassword)
                    PasswordSection(state, profile, viewModel, onForgotPassword)
                    Section(stringResource(R.string.settings_privacy)) {
                        SecondaryButton(onClick = onOpenBlocked) { Text(stringResource(R.string.navigation_blocked_people)) }
                        SecondaryButton(onClick = onOpenMyReports) { Text(stringResource(R.string.settings_my_reports)) }
                    }
                    ExportSection(state, viewModel)
                    DeleteSection(state, profile, viewModel, onForgotPassword)
                }
            }
            Section(stringResource(R.string.settings_about)) {
                UpdateRow(update, onCheckUpdates, onDownloadUpdate)
                LegalDoc.entries.forEach { doc -> LinkButton(onClick = { onOpenLegal(doc) }) { Text(stringResource(doc.titleRes)) } }
                // D-103: the code is AGPL-3.0-or-later; both links open in the browser.
                LinkButton(onClick = onOpenLicenses) { Text(stringResource(R.string.settings_licenses)) }
                LinkButton(onClick = onOpenSourceCode) { Text(stringResource(R.string.settings_source_code)) }
            }
        }
    }
    if (viewModel != null && state?.confirmDelete == true) {
        ConfirmDialog(
            title = stringResource(R.string.settings_delete_your_account),
            text = stringResource(R.string.settings_delete_confirmation),
            confirmLabel = stringResource(R.string.settings_delete_account),
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::cancelDelete,
        )
    }
}

/** The app's version and "Check for updates" (V6 in docs/mobile/android-contract.md). */
@Composable
private fun UpdateRow(update: UpdateUiState, onCheck: () -> Unit, onDownload: () -> Unit) {
    Text(stringResource(R.string.settings_app_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
    val available = update.available
    val message = when {
        update.status == CheckStatus.Checking -> stringResource(R.string.settings_checking_for_updates)
        update.status == CheckStatus.Failed -> stringResource(R.string.settings_update_check_failed)
        available != null -> stringResource(R.string.settings_update_available, available.versionName)
        update.status == CheckStatus.UpToDate -> stringResource(R.string.settings_up_to_date)
        else -> null
    }
    message?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    if (available != null && update.status != CheckStatus.Checking) {
        ActionButton(onClick = onDownload) { Text(stringResource(R.string.update_download)) }
    }
    SecondaryButton(onClick = onCheck, enabled = update.status != CheckStatus.Checking) {
        Text(stringResource(R.string.settings_check_for_updates))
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
    Section(stringResource(R.string.profile_profile)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (profile.avatarUrl != null) {
                AsyncImage(
                    model = profile.avatarUrl,
                    contentDescription = stringResource(R.string.settings_your_avatar),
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
                ) { Text(if (state.avatarStatus.isBusy) stringResource(R.string.common_saving) else stringResource(R.string.settings_choose_avatar)) }
                if (profile.avatarUrl != null) {
                    LinkButton(onClick = viewModel::clearAvatar, enabled = !state.avatarStatus.isBusy) { Text(stringResource(R.string.settings_remove_avatar)) }
                }
            }
        }
        Text(
            stringResource(R.string.settings_jpeg_png_or_webp_up),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StatusText(state.avatarStatus)
        val enabled = !state.profileStatus.isBusy
        OutlinedTextField(
            value = state.displayName,
            onValueChange = viewModel::onDisplayNameChange,
            label = { Text(stringResource(R.string.account_display_name)) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.bio,
            onValueChange = viewModel::onBioChange,
            label = { Text(stringResource(R.string.settings_bio)) },
            minLines = 3,
            enabled = enabled,
            isError = state.bio.codePointLength() > BIO_MAX,
            supportingText = { Text(stringResource(R.string.common_character_count, state.bio.codePointLength(), BIO_MAX)) },
            modifier = Modifier.fillMaxWidth(),
        )
        StatusText(state.profileStatus)
        ActionButton(onClick = viewModel::saveProfile, enabled = enabled) { Text(if (enabled) stringResource(R.string.settings_save_profile) else stringResource(R.string.common_saving)) }
    }
}

/** An account made with Google has no password to confirm with. */
@Composable
private fun NeedsPassword(onForgotPassword: () -> Unit) {
    Text(stringResource(R.string.settings_your_account_has_no_password))
    LinkButton(onClick = onForgotPassword) { Text(stringResource(R.string.forgot_password_title)) }
}

@Composable
private fun EmailSection(
    state: SettingsUiState,
    profile: OwnProfile,
    viewModel: SettingsViewModel,
    onForgotPassword: () -> Unit,
) = Section(stringResource(R.string.settings_email_address)) {
    Text(stringResource(R.string.settings_current_address, profile.email))
    if (!profile.hasPassword) {
        NeedsPassword(onForgotPassword)
        return@Section
    }
    val enabled = !state.emailStatus.isBusy
    EmailField(state.newEmail, viewModel::onNewEmailChange, null, enabled, label = stringResource(R.string.settings_new_email_address))
    PasswordField(
        value = state.emailPassword,
        onValueChange = viewModel::onEmailPasswordChange,
        error = null,
        enabled = enabled,
        onDone = viewModel::changeEmail,
        label = stringResource(R.string.settings_password_to_confirm_the_change),
    )
    StatusText(state.emailStatus)
    ActionButton(onClick = viewModel::changeEmail, enabled = enabled) { Text(if (enabled) stringResource(R.string.settings_change_email) else stringResource(R.string.common_sending)) }
}

@Composable
private fun PasswordSection(
    state: SettingsUiState,
    profile: OwnProfile,
    viewModel: SettingsViewModel,
    onForgotPassword: () -> Unit,
) = Section(stringResource(R.string.account_password)) {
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
        label = stringResource(R.string.settings_current_password),
    )
    PasswordField(
        value = state.newPassword,
        onValueChange = viewModel::onNewPasswordChange,
        error = null,
        enabled = enabled,
        onDone = viewModel::changePassword,
        label = stringResource(R.string.settings_new_password),
    )
    PasswordRules(state.newPassword)
    StatusText(state.passwordStatus)
    ActionButton(onClick = viewModel::changePassword, enabled = enabled) { Text(if (enabled) stringResource(R.string.settings_change_password) else stringResource(R.string.common_saving)) }
}

@Composable
private fun ExportSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    val resolver = LocalContext.current.contentResolver
    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) viewModel.export { resolver.openOutputStream(uri, "wt") }
    }
    Section(stringResource(R.string.settings_your_data)) {
        Text(stringResource(R.string.settings_save_a_copy_of_everything))
        StatusText(state.exportStatus)
        SecondaryButton(onClick = { creator.launch("watify-export.json") }, enabled = !state.exportStatus.isBusy) {
            Text(if (state.exportStatus.isBusy) stringResource(R.string.common_saving) else stringResource(R.string.settings_export_my_data))
        }
    }
}

@Composable
private fun DeleteSection(
    state: SettingsUiState,
    profile: OwnProfile,
    viewModel: SettingsViewModel,
    onForgotPassword: () -> Unit,
) = Section(stringResource(R.string.settings_delete_account)) {
    Text(stringResource(R.string.settings_deleting_your_account_removes_your))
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
        label = stringResource(R.string.settings_password_to_confirm_deleting),
    )
    StatusText(state.deleteStatus)
    SecondaryButton(
        onClick = viewModel::requestDelete,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) { Text(if (enabled) stringResource(R.string.settings_delete_account) else stringResource(R.string.playlist_deleting)) }
}
