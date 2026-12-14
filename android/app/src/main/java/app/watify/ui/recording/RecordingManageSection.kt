package app.watify.ui.recording

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.watify.ui.common.WatCard
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.LinkButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.VisibilityChooser
import app.watify.ui.upload.UploadValidation

/**
 * Pozycje menu „⋮” odtwarzacza: „Edytuj nagranie” / „Usuń nagranie” — gdy [RecordingManageViewModel] na to pozwala
 * (etap 7; wcześniej przyciski w treści).
 */
@Composable
fun manageMenuActions(viewModel: RecordingManageViewModel): List<PlayerMenuAction> {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (state.recording == null) return emptyList()
    val busy = state.isDeleting || state.isEditing
    return buildList {
        if (state.canEdit) add(PlayerMenuAction("Edytuj nagranie", Icons.Filled.Edit, enabled = !busy, onClick = viewModel::startEdit))
        if (state.canDelete) {
            add(
                PlayerMenuAction(
                    if (state.isDeleting) "Usuwanie…" else "Usuń nagranie",
                    Icons.Filled.Delete,
                    enabled = !state.isDeleting,
                    destructive = true,
                    onClick = viewModel::requestDelete,
                ),
            )
        }
    }
}

/**
 * Formularz edycji, stan / błąd usuwania i okno potwierdzenia (opis w docs/mobile-spec.md, etap 5). Wyzwalacze
 * są w menu „⋮” ([manageMenuActions]); otwarty formularz przewija się do widoku.
 */
@Composable
fun RecordingManageSection(viewModel: RecordingManageViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val recording = state.recording ?: return
    if (!state.canEdit && !state.canDelete) return

    if (state.isEditing) {
        val bringIntoView = remember { BringIntoViewRequester() }
        LaunchedEffect(Unit) { bringIntoView.bringIntoView() }
        Box(Modifier.bringIntoViewRequester(bringIntoView)) { EditForm(state, viewModel) }
    } else if (state.isDeleting) {
        Text("Usuwanie…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    state.deleteError?.let { ErrorMessage(it) }

    if (state.confirmDelete) {
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Usunąć nagranie?") },
            text = {
                Text(
                    "Nagranie „${recording.title}” zostanie usunięte razem z ocenami, polubieniami " +
                        "i komentarzami. Tego nie da się cofnąć.",
                )
            },
            confirmButton = {
                LinkButton(
                    onClick = viewModel::confirmDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Usuń") }
            },
            dismissButton = { LinkButton(onClick = viewModel::cancelDelete) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun EditForm(state: RecordingManageUiState, viewModel: RecordingManageViewModel) {
    val length = state.titleDraft.codePointCount(0, state.titleDraft.length)
    val max = UploadValidation.TITLE_MAX
    WatCard(contentPadding = PaddingValues(16.dp)) {
        Column(Modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = state.titleDraft,
                onValueChange = { viewModel.onTitleChange(UploadValidation.limitCodePoints(it, max)) },
                label = { Text("Tytuł") },
                singleLine = true,
                enabled = !state.isSaving,
                isError = state.titleError != null,
                supportingText = {
                    Text(
                        "$length/$max znaków",
                        modifier = Modifier.semantics { contentDescription = "$length z $max znaków" },
                    )
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            state.titleError?.let { ErrorMessage(it) }
            VisibilityChooser(
                selected = state.visibilityDraft,
                onSelect = viewModel::onVisibilityChange,
                enabled = !state.isSaving,
            )
            state.saveError?.let { ErrorMessage(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = viewModel::save, enabled = !state.isSaving) {
                    Text(if (state.isSaving) "Zapisywanie…" else "Zapisz")
                }
                SecondaryButton(onClick = viewModel::cancelEdit, enabled = !state.isSaving) { Text("Anuluj") }
            }
        }
    }
}
