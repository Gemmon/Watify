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
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.tracks.Visibility
import app.watify.data.upload.ContentResolverFiles
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ChoiceChip
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCover
import app.watify.ui.common.visibilityLabel
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the owner's "Edit details" and "Delete track" in the player's "⋮" menu open (#122): the edit
 * sheet, the delete confirmation, and an error from either once the sheet is closed.
 */
@Composable
fun TrackEditDialogs(viewModel: TrackEditViewModel, ownerViewModel: TrackOwnerViewModel, files: ContentResolverFiles) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val track = state.track ?: return
    if (state.isOpen) EditSheet(viewModel, ownerViewModel, files)
    if (state.confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.track_delete_confirm, track.title),
            text = stringResource(R.string.track_delete_explanation),
            confirmLabel = stringResource(R.string.playlist_delete),
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::cancelDelete,
        )
    }
    if (!state.isOpen) {
        state.error?.let { message ->
            AlertDialog(
                onDismissRequest = viewModel::dismissError,
                text = { Text(message) },
                confirmButton = { TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.common_ok)) } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditSheet(viewModel: TrackEditViewModel, ownerViewModel: TrackOwnerViewModel, files: ContentResolverFiles) {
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
            Text(stringResource(R.string.track_edit_details), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            if (state.canChangeCover) {
                val change = state.coverChange
                val hasCover = change is CoverChange.Replace || (change == null && track.coverSmallUrl != null)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val shape = Modifier.size(72.dp).clip(MaterialTheme.shapes.small)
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
                        ) { Text(stringResource(if (hasCover) R.string.track_edit_change_cover else R.string.track_edit_add_cover)) }
                        if (hasCover) {
                            LinkButton(onClick = viewModel::removeCover, enabled = enabled && !state.isCoverProcessing) {
                                Text(stringResource(R.string.upload_remove_cover))
                            }
                        }
                        if (change != null) {
                            LinkButton(onClick = viewModel::keepCover, enabled = enabled) { Text(stringResource(R.string.track_edit_keep_cover)) }
                        }
                    }
                }
                when {
                    change is CoverChange.Replace -> Hint(stringResource(R.string.track_edit_cover_on_save))
                    change == CoverChange.Remove -> Hint(stringResource(R.string.track_edit_cover_removed_on_save))
                    state.isCoverProcessing -> Hint(stringResource(R.string.track_edit_cover_preparing))
                }
            }
            OutlinedTextField(
                value = state.title,
                onValueChange = viewModel::onTitleChange,
                label = { Text(stringResource(R.string.playlist_title)) },
                singleLine = true,
                enabled = enabled,
                isError = state.titleError != null,
                supportingText = state.titleError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.description,
                onValueChange = viewModel::onDescriptionChange,
                label = { Text(stringResource(R.string.track_edit_description)) },
                minLines = 2,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.tags,
                onValueChange = viewModel::onTagsChange,
                label = { Text(stringResource(R.string.track_edit_tags)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.common_visibility))
                listOf(Visibility.Public, Visibility.Private).forEach { value ->
                    ChoiceChip(
                        visibilityLabel(value),
                        selected = state.visibility == value,
                        onClick = { viewModel.onVisibilityChange(value) },
                        enabled = enabled,
                    )
                }
            }
            state.error?.let { ErrorMessage(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(onClick = { leaving(viewModel::save) }, enabled = enabled) { Text(stringResource(if (state.isBusy) R.string.common_saving else R.string.track_edit_save)) }
                LinkButton(onClick = { leaving(viewModel::close) }, enabled = enabled) { Text(stringResource(R.string.common_cancel)) }
            }
            CorrectionsForm(ownerViewModel)
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
