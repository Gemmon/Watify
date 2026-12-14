package app.watify.ui.playlists

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.common.Cover
import app.watify.ui.common.SecondaryButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.watify.data.recordings.Recording
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.PLAYLIST_MAX_RECORDINGS
import app.watify.ui.common.formatDuration

/**
 * Panel „Dodaj nagrania” jako elementy listy ekranu playlisty (nad wpisami, ta sama `LazyColumn`):
 * nagłówek z „Gotowe”, wyszukiwarka, komunikaty, jedna strona wyników.
 */
internal fun LazyListScope.addRecordingsPanel(
    state: AddRecordingsUiState,
    viewModel: AddRecordingsViewModel,
    onClose: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    item(key = "add-header") { PanelHeader(state, viewModel, onClose) }
    when {
        state.isLoading -> item(key = "add-loading") {
            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        state.error != null -> item(key = "add-error") {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ErrorMessage(state.error)
                SecondaryButton(onClick = viewModel::retry) { Text("Spróbuj ponownie") }
            }
        }
        state.results.isEmpty() -> item(key = "add-empty") {
            Text(
                "Nic nie znaleziono.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
        else -> items(state.results, key = { "add-${it.id}" }) { recording ->
            ResultRow(recording, state, onAdd = { viewModel.add(recording) }, onOpenProfile = onOpenProfile)
        }
    }
    item(key = "add-end") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
}

@Composable
private fun PanelHeader(state: AddRecordingsUiState, viewModel: AddRecordingsViewModel, onClose: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(Modifier.padding(bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Dodaj nagrania",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            SecondaryButton(onClick = onClose) { Text("Gotowe") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = { Text("Szukaj nagrań do dodania") },
                placeholder = { Text("Tytuł lub twórca…") },
                singleLine = true,
                isError = state.queryError != null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.submit() }),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = viewModel::submit) { Text("Szukaj") }
        }
        state.queryError?.let { ErrorMessage(it) }
        if (state.isFull) ErrorMessage("Playlista jest pełna — limit to $PLAYLIST_MAX_RECORDINGS nagrań.")
        state.addError?.let { ErrorMessage(it) }
        Text(
            (state.submittedQuery?.let { "Wyniki dla „$it”" } ?: "Najnowsze nagrania") +
                " — wyszukiwarka pokazuje tylko nagrania publiczne; niepubliczne dodasz przyciskiem " +
                "„Dodaj do playlisty” na ekranie nagrania.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ResultRow(
    recording: Recording,
    state: AddRecordingsUiState,
    onAdd: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val present = recording.id in state.presentIds
    val adding = state.addingId == recording.id
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(recording.id, Modifier.size(40.dp).clip(MaterialTheme.shapes.small))
        Column(Modifier.weight(1f)) {
            Text(
                recording.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = false)) {
                    AuthorLink(recording.authorName, recording.authorName, recording.ownerId, onOpenProfile)
                }
                Text(
                    formatDuration(recording.durationSeconds),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val label = if (present) "${recording.title} — już w playliście" else "Dodaj „${recording.title}”"
        SecondaryButton(
            onClick = onAdd,
            enabled = !present && !state.isFull && state.addingId == null,
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Text(
                when {
                    present -> "W playliście"
                    adding -> "Dodawanie…"
                    else -> "Dodaj"
                },
            )
        }
    }
}
