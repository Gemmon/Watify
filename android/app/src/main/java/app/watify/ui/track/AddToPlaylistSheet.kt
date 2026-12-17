package app.watify.ui.track

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.playlists.Playlist
import app.watify.data.tracks.Visibility
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.VisibilityBadge
import app.watify.ui.common.describe
import app.watify.ui.common.tracksLabel

/** Own playlists and a form for a new one, while the sheet is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(viewModel: AddToPlaylistViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (!state.isAvailable || !state.isOpen) return
    ModalBottomSheet(onDismissRequest = viewModel::close) { SheetContent(state, viewModel) }
}

@Composable
private fun SheetContent(state: AddToPlaylistUiState, viewModel: AddToPlaylistViewModel) {
    val list = state.playlists
    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.navigation_add_to_playlist),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        when {
            list.items.isEmpty() && list.error != null -> {
                ErrorMessage(list.error)
                SecondaryButton(onClick = viewModel::retry) { Text(stringResource(R.string.common_retry)) }
            }
            list.items.isEmpty() && list.endReached -> Text(
                stringResource(R.string.playlist_you_have_no_playlists_yet),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            list.items.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            else -> Column {
                list.items.forEach { PlaylistRow(it, state, onAdd = { viewModel.add(it.id) }) }
                if (!list.endReached) {
                    list.loadMoreError?.let { ErrorMessage(it) }
                    LinkButton(onClick = viewModel::loadMore, enabled = !list.isLoadingMore) { Text(stringResource(R.string.playlist_show_more)) }
                }
            }
        }
        state.addError?.let { ErrorMessage(it) }
        NewPlaylistForm(state, viewModel)
    }
}

@Composable
private fun PlaylistRow(playlist: Playlist, state: AddToPlaylistUiState, onAdd: () -> Unit) {
    val isAdded = playlist.id in state.addedTo
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    playlist.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (playlist.visibility == Visibility.Private) VisibilityBadge()
            }
            Text(
                tracksLabel(playlist.trackCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SecondaryButton(
            onClick = onAdd,
            enabled = !isAdded && !playlist.isRemoved && state.addingTo == null && !state.isCreating,
            modifier = Modifier.describe(if (isAdded) stringResource(R.string.playlist_added_to, playlist.title) else stringResource(R.string.playlist_add_to, playlist.title)),
        ) {
            Text(
                when {
                    isAdded -> stringResource(R.string.playlist_added)
                    state.addingTo == playlist.id -> stringResource(R.string.playlist_adding)
                    else -> stringResource(R.string.playlist_add)
                },
            )
        }
    }
}

@Composable
private fun NewPlaylistForm(state: AddToPlaylistUiState, viewModel: AddToPlaylistViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.menu_new_playlist), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.newTitle,
                onValueChange = viewModel::onNewTitleChange,
                label = { Text(stringResource(R.string.playlist_title)) },
                singleLine = true,
                enabled = !state.isCreating,
                isError = state.newTitleError != null,
                supportingText = state.newTitleError?.let { error -> { Text(error) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { viewModel.createAndAdd() }),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = viewModel::createAndAdd,
                enabled = !state.isCreating,
                modifier = Modifier.padding(top = 8.dp),
            ) { Text(if (state.isCreating) stringResource(R.string.playlist_creating) else stringResource(R.string.playlist_create)) }
        }
        state.createError?.let { ErrorMessage(it) }
    }
}
