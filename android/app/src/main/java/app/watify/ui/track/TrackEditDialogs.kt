package app.watify.ui.track

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.tracks.Visibility
import app.watify.data.upload.ContentResolverFiles
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCover
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the owner's "Edit details" and "Delete track" in the player's "⋮" menu open (#122): the edit
 * sheet, the delete confirmation, and an error from either once the sheet is closed.
 */
@Composable
fun TrackEditDialogs(viewModel: TrackEditViewModel, files: ContentResolverFiles) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val track = state.track ?: return
    if (state.isOpen) EditSheet(viewModel, files)
    if (state.confirmDelete) {
        ConfirmDialog(
            title = "Delete “${track.title}”?",
            text = "Its likes, comments and places in playlists go too. This cannot be undone.",
            confirmLabel = "Delete",
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::cancelDelete,
        )
    }
    if (!state.isOpen) {
        state.error?.let { message ->
            AlertDialog(
                onDismissRequest = viewModel::dismissError,
                text = { Text(message) },
                confirmButton = { TextButton(onClick = viewModel::dismissError) { Text("OK") } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditSheet(viewModel: TrackEditViewModel, files: ContentResolverFiles) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val track = state.track ?: return
    val enabled = !state.isBusy
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val image = withContext(Dispatchers.IO) { files.describe(uri)?.let(files::open) }
                viewModel.setCover(image, preview = uri)
            }
        }
    }
    // Leaving the sheet with a field focused and the keyboard up made the screen below hand focus to
    // its first text field, the comment box, and scroll to it: let go of both first.
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun leaving(then: () -> Unit) {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        then()
    }
    ModalBottomSheet(onDismissRequest = { leaving(viewModel::close) }) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Edit details", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            if (state.canChangeCover) {
                val change = state.coverChange
                val hasCover = change is CoverChange.Replace || (change == null && track.coverSmallUrl != null)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val shape = Modifier.size(72.dp).clip(MaterialTheme.shapes.medium)
                    when (change) {
                        is CoverChange.Replace -> AsyncImage(
                            model = change.preview,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = shape,
                        )
                        CoverChange.Remove -> TrackCover(track.id, null, shape)
                        null -> TrackCover(track.id, track.coverSmallUrl, shape, version = track.coverVersion)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SecondaryButton(
                            onClick = { picker.launch(arrayOf("image/jpeg", "image/png", "image/webp")) },
                            enabled = enabled && !state.isCoverProcessing,
                        ) { Text(if (hasCover) "Change cover" else "Add cover") }
                        if (hasCover) {
                            LinkButton(onClick = viewModel::removeCover, enabled = enabled && !state.isCoverProcessing) {
                                Text("Remove cover")
                            }
                        }
                        if (change != null) {
                            LinkButton(onClick = viewModel::keepCover, enabled = enabled) { Text("Keep the current cover") }
                        }
                    }
                }
                when {
                    change is CoverChange.Replace -> Hint("The new cover is used when you save.")
                    change == CoverChange.Remove -> Hint("The cover goes when you save.")
                    state.isCoverProcessing -> Hint("Preparing the new cover…")
                }
            }
            OutlinedTextField(
                value = state.title,
                onValueChange = viewModel::onTitleChange,
                label = { Text("Title") },
                singleLine = true,
                enabled = enabled,
                isError = state.titleError != null,
                supportingText = state.titleError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.description,
                onValueChange = viewModel::onDescriptionChange,
                label = { Text("Description") },
                minLines = 2,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.tags,
                onValueChange = viewModel::onTagsChange,
                label = { Text("Tags, separated by commas") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Visibility")
                listOf(Visibility.Public to "Public", Visibility.Private to "Private").forEach { (value, label) ->
                    FilterChip(
                        selected = state.visibility == value,
                        onClick = { viewModel.onVisibilityChange(value) },
                        label = { Text(label) },
                        enabled = enabled,
                    )
                }
            }
            state.error?.let { ErrorMessage(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { leaving(viewModel::save) }, enabled = enabled) { Text(if (state.isBusy) "Saving…" else "Save changes") }
                LinkButton(onClick = { leaving(viewModel::close) }, enabled = enabled) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
