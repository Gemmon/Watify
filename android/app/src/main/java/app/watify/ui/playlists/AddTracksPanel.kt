package app.watify.ui.playlists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.watify.data.tracks.Track
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.PLAYLIST_MAX_TRACKS
import app.watify.ui.common.RETRY
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCover
import app.watify.ui.common.formatDuration
import app.watify.ui.theme.TABULAR_NUMS

/** The "Add tracks" panel as items of the playlist's own list: a search and one page of results. */
internal fun LazyListScope.addTracksPanel(
    state: AddTracksUiState,
    viewModel: AddTracksViewModel,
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
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ErrorMessage(state.error)
                SecondaryButton(onClick = viewModel::retry) { Text(RETRY) }
            }
        }
        state.results.isEmpty() -> item(key = "add-empty") {
            Text(
                "Nothing found.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
        else -> items(state.results, key = { "add-${it.id}" }, contentType = { "result" }) { track ->
            ResultRow(track, state, onAdd = { viewModel.add(track) }, onOpenProfile = onOpenProfile)
        }
    }
    item(key = "add-end") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
}

@Composable
private fun PanelHeader(state: AddTracksUiState, viewModel: AddTracksViewModel, onClose: () -> Unit) {
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(Modifier.padding(bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Add tracks",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            SecondaryButton(onClick = onClose) { Text("Done") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = { Text("Search for tracks") },
                placeholder = { Text("Title, tag or creator") },
                singleLine = true,
                isError = state.queryError != null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.submit() }),
                modifier = Modifier.weight(1f),
            )
            ActionButton(onClick = viewModel::submit) { Text("Search") }
        }
        state.queryError?.let { ErrorMessage(it) }
        if (state.isFull) ErrorMessage("The playlist is full: it holds $PLAYLIST_MAX_TRACKS tracks.")
        state.addError?.let { ErrorMessage(it) }
        Text(
            state.submittedQuery?.let { "Results for “$it”" } ?: "The newest tracks",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ResultRow(
    track: Track,
    state: AddTracksUiState,
    onAdd: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val present = track.id in state.presentIds
    val adding = state.addingId == track.id
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TrackCover(
            track.id,
            track.coverSmallUrl,
            Modifier.size(40.dp).clip(MaterialTheme.shapes.small),
            version = track.coverVersion,
        )
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = false)) {
                    AuthorLink(track.authorName, track.authorName, track.ownerId, onOpenProfile)
                }
                Text(
                    track.durationSeconds?.let(::formatDuration).orEmpty(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val label = if (present) "Add ${track.title} again" else "Add ${track.title}"
        SecondaryButton(
            onClick = onAdd,
            enabled = !state.isFull && state.addingId == null,
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Text(
                when {
                    adding -> "Adding…"
                    present -> "Add again"
                    else -> "Add"
                },
            )
        }
    }
}
