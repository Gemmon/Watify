package app.watify.ui.track

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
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
import app.watify.ui.common.WatCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The owner's "Edit details" and "Delete track", with the sheet and the confirmation they open (#122). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackEditSection(viewModel: TrackEditViewModel, files: ContentResolverFiles, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val track = state.track ?: return
    if (!state.canEdit && !state.canDelete) return
    WatCard(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Details and cover", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (state.isCoverProcessing) {
                Text(
                    "Preparing the new cover…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.canEdit) SecondaryButton(onClick = viewModel::open, enabled = !state.isBusy) { Text("Edit details") }
                if (state.canDelete) {
                    LinkButton(onClick = viewModel::requestDelete, enabled = !state.isBusy) {
                        Text("Delete track", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (!state.isOpen) state.error?.let { ErrorMessage(it) }
        }
    }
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
                viewModel.setCover(image)
            }
        }
    }
    ModalBottomSheet(onDismissRequest = viewModel::close) {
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TrackCover(
                        track.id,
                        track.coverSmallUrl,
                        modifier = Modifier.size(72.dp).clip(MaterialTheme.shapes.medium),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SecondaryButton(
                            onClick = { picker.launch(arrayOf("image/jpeg", "image/png", "image/webp")) },
                            enabled = enabled && !state.isCoverProcessing,
                        ) { Text(if (track.coverSmallUrl == null) "Add cover" else "Change cover") }
                        if (track.coverSmallUrl != null) {
                            LinkButton(onClick = viewModel::removeCover, enabled = enabled && !state.isCoverProcessing) {
                                Text("Remove cover")
                            }
                        }
                    }
                }
                if (state.isCoverProcessing) Text("Preparing the new cover…", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                Button(onClick = viewModel::save, enabled = enabled) { Text(if (state.isBusy) "Saving…" else "Save changes") }
                LinkButton(onClick = viewModel::close, enabled = enabled) { Text("Cancel") }
            }
        }
    }
}
