package app.watify.ui.recording

import app.watify.ui.common.SecondaryButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.recordings.Visibility
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.PlaylistBadge
import app.watify.ui.common.WatIcons
import app.watify.ui.common.playlistCountLabel

/**
 * Pozycja menu „⋮” odtwarzacza „Dodaj do playlisty” (tylko `isAvailable`, czyli zalogowany) — otwiera arkusz
 * [AddToPlaylistSheet].
 */
@Composable
fun addToPlaylistMenuAction(viewModel: AddToPlaylistViewModel): PlayerMenuAction? {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (!state.isAvailable) return null
    return PlayerMenuAction("Dodaj do playlisty", WatIcons.Playlists, onClick = viewModel::open)
}

/** `ModalBottomSheet` z listą własnych playlist, gdy `isOpen` (slot `manage` ekranu nagrania, WatifyNavHost). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(viewModel: AddToPlaylistViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (!state.isAvailable || !state.isOpen) return
    ModalBottomSheet(onDismissRequest = viewModel::close) {
        SheetContent(state, viewModel)
    }
}

@Composable
private fun SheetContent(state: AddToPlaylistUiState, viewModel: AddToPlaylistViewModel) {
    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Dodaj do playlisty",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        when {
            state.isLoading -> Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
            state.error != null -> {
                ErrorMessage(state.error)
                SecondaryButton(onClick = viewModel::retry) { Text("Spróbuj ponownie") }
            }
            state.rows.isEmpty() -> Text(
                "Nie masz jeszcze playlist.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> {
                Column {
                    state.rows.forEach { row ->
                        PlaylistChoiceRow(row, onToggle = { viewModel.toggle(row.playlist.id) })
                    }
                }
                if (state.truncated) {
                    Text(
                        "Pokazano ${state.rows.size} najnowszych playlist — starszych tu nie widać.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        state.actionError?.let { ErrorMessage(it) }
        NewPlaylistForm(state, viewModel)
    }
}

/** Cały wiersz jest polem wyboru; w trakcie zmiany — nieaktywny, z docelowym stanem (optymistycznie). */
@Composable
private fun PlaylistChoiceRow(row: PlaylistChoice, onToggle: () -> Unit) {
    val playlist = row.playlist
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = row.checked, enabled = !row.isPending, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = row.checked, onCheckedChange = null, enabled = !row.isPending)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    playlist.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (playlist.visibility == Visibility.Unlisted) PlaylistBadge()
            }
            Text(
                playlistCountLabel(playlist.itemCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NewPlaylistForm(state: AddToPlaylistUiState, viewModel: AddToPlaylistViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Nowa playlista", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.newName,
                onValueChange = viewModel::onNewNameChange,
                label = { Text("Nazwa playlisty") },
                singleLine = true,
                enabled = !state.isCreating,
                isError = state.newNameError != null,
                supportingText = state.newNameError?.let { error -> { Text(error) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { viewModel.createAndAdd() }),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = viewModel::createAndAdd,
                enabled = !state.isCreating,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text(if (state.isCreating) "Tworzenie…" else "Utwórz")
            }
        }
        state.createError?.let { ErrorMessage(it) }
    }
}
