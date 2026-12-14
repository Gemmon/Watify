package app.watify.ui.upload

import app.watify.ui.common.SecondaryButton
import app.watify.ui.menu.BackButton
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.upload.ContentResolverFiles
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.VisibilityChooser
import app.watify.ui.common.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Typy dla systemowego selektora; walidacja i tak po rozszerzeniu (UploadValidation). */
private val PICKER_MIME_TYPES = arrayOf(
    "audio/*",
    "application/ogg",
    "application/x-ogg",
    "application/flac",
    "application/x-flac",
)

/** Formularz wgrywania; efekty z [UploadViewModel.effects] przekazuje do callbacków. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadScreen(
    viewModel: UploadViewModel,
    files: ContentResolverFiles,
    onRequireLogin: () -> Unit,
    onUploaded: (recordingId: String) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnRequireLogin by rememberUpdatedState(onRequireLogin)
    val currentOnUploaded by rememberUpdatedState(onUploaded)
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                UploadEffect.RequireLogin -> currentOnRequireLogin()
                is UploadEffect.Uploaded -> currentOnUploaded(effect.recordingId)
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult // anulowano — stan bez zmian
        scope.launch {
            // Zapytanie do ContentResolver poza wątkiem UI.
            val picked = withContext(Dispatchers.IO) { files.describe(uri) }
            viewModel.onFileSelected(picked)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Dodaj nagranie") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            FileField(
                state = state,
                onPick = { picker.launch(PICKER_MIME_TYPES) },
            )

            OutlinedTextField(
                value = state.title,
                onValueChange = { viewModel.onTitleChange(UploadValidation.limitCodePoints(it, UploadValidation.TITLE_MAX)) },
                label = { Text("Tytuł") },
                singleLine = true,
                enabled = !state.isSending,
                isError = state.titleError != null,
                supportingText = {
                    Text(
                        state.titleError
                            ?: "${state.title.codePointCount(0, state.title.length)}/${UploadValidation.TITLE_MAX}",
                    )
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            VisibilityChooser(
                selected = state.visibility,
                onSelect = viewModel::onVisibilityChange,
                enabled = !state.isSending,
            )

            state.authorName?.let { name ->
                Text(
                    buildAnnotatedString {
                        append("Nagranie zostanie dodane jako ")
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(name) }
                        append(".")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            state.error?.let { ErrorMessage(it) }

            Button(
                onClick = viewModel::submit,
                enabled = state.canSubmit,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Text("Wysyłanie…", modifier = Modifier.padding(start = 12.dp))
                } else {
                    Text("Wyślij")
                }
            }
        }
    }
}

@Composable
private fun FileField(state: UploadUiState, onPick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Plik audio", style = MaterialTheme.typography.titleSmall)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SecondaryButton(onClick = onPick, enabled = !state.isSending) { Text("Wybierz plik") }
            state.file?.let { file ->
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                    file.sizeBytes?.let {
                        Text(
                            formatSize(it),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Text(
            "${UploadValidation.ALLOWED_EXTENSIONS.joinToString(", ")} · do ${UploadValidation.MAX_UPLOAD_MB} MB",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.fileError?.let { ErrorMessage(it) }
    }
}
