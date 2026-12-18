package app.watify.ui.upload

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.upload.ContentResolverFiles
import app.watify.data.upload.PickedFile
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadStage
import app.watify.ui.common.ActionButton
import app.watify.ui.common.Cover
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.VisibilityChooser
import app.watify.ui.common.WatCard
import app.watify.ui.common.codePointLength
import app.watify.ui.common.formatSize
import app.watify.ui.menu.BackButton
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AUDIO_TYPES = (listOf("audio/*") + UploadValidation.OTHER_AUDIO_TYPES).toTypedArray()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadScreen(
    viewModel: UploadViewModel,
    files: ContentResolverFiles,
    onRequireLogin: () -> Unit,
    /** Shows the terms; the action runs once they are accepted. */
    onRequireTerms: (then: () -> Unit) -> Unit,
    onOpenTrack: (String) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val requireLogin by rememberUpdatedState(onRequireLogin)
    val requireTerms by rememberUpdatedState(onRequireTerms)
    val openTrack by rememberUpdatedState(onOpenTrack)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                UploadEffect.RequireLogin -> requireLogin()
                is UploadEffect.RequireTerms -> requireTerms {
                    if (effect.jobId == null) viewModel.submit() else viewModel.retry(effect.jobId)
                }
                is UploadEffect.Published -> openTrack(effect.trackId)
            }
        }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.upload_title)) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.uploads.isNotEmpty()) {
                Text(stringResource(R.string.upload_your_uploads), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                state.uploads.forEach { job -> key(job.id) { UploadCard(job, state, viewModel, onOpenTrack) } }
                Text(stringResource(R.string.upload_new_track), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            Form(state, viewModel, files)
        }
    }
}

/** A launcher that describes the picked file off the main thread and keeps the right to read it. */
@Composable
private fun rememberFilePicker(files: ContentResolverFiles, onPicked: (PickedFile?) -> Unit): (Array<String>) -> Unit {
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            onPicked(
                withContext(Dispatchers.IO) {
                    files.keepAccess(uri)
                    files.describe(uri)
                },
            )
        }
    }
    return launcher::launch
}

@Composable
private fun Form(state: UploadUiState, viewModel: UploadViewModel, files: ContentResolverFiles) {
    val pickAudio = rememberFilePicker(files, viewModel::onAudioPicked)
    val pickCover = rememberFilePicker(files, viewModel::onCoverPicked)
    FileField(stringResource(R.string.upload_audio_file), stringResource(R.string.upload_up_to_200_mb_and), state.audio, state.audioError, stringResource(R.string.upload_choose_audio)) {
        pickAudio(AUDIO_TYPES)
    }
    OutlinedTextField(
        value = state.title,
        onValueChange = viewModel::onTitleChange,
        label = { Text(stringResource(R.string.playlist_title)) },
        singleLine = true,
        isError = state.titleError != null,
        supportingText = { Text(state.titleError ?: stringResource(R.string.common_character_count, state.title.codePointLength(), UploadValidation.TITLE_MAX)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    FileField(stringResource(R.string.upload_cover_optional), stringResource(R.string.upload_jpeg_png_or_webp_up), state.cover, state.coverError, stringResource(R.string.upload_choose_cover)) {
        pickCover(UploadValidation.COVER_TYPES.toTypedArray())
    }
    CoverPreview(state, viewModel::onCoverRemoved)
    OutlinedTextField(
        value = state.description,
        onValueChange = viewModel::onDescriptionChange,
        label = { Text(stringResource(R.string.upload_description_optional)) },
        minLines = 3,
        isError = state.descriptionError != null,
        supportingText = state.descriptionError?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.tags,
        onValueChange = viewModel::onTagsChange,
        label = { Text(stringResource(R.string.upload_tags_optional)) },
        singleLine = true,
        isError = state.tagsError != null,
        supportingText = { Text(state.tagsError ?: stringResource(R.string.upload_separate_them_with_commas_at, UploadValidation.TAGS_MAX)) },
        modifier = Modifier.fillMaxWidth(),
    )
    VisibilityChooser(
        selected = state.visibility,
        onSelect = viewModel::onVisibilityChange,
        privateHint = stringResource(R.string.upload_only_you_can_see_and),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(state.publishWhenReady, role = Role.Checkbox, onValueChange = viewModel::onPublishWhenReadyChange)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The whole row handles the tap: a bigger target and one node for TalkBack.
        Checkbox(checked = state.publishWhenReady, onCheckedChange = null)
        Text(stringResource(R.string.upload_publish_when_ready), modifier = Modifier.padding(start = 8.dp))
    }
    ActionButton(onClick = viewModel::submit, modifier = Modifier.fillMaxWidth(), enabled = !state.isFindingCover) { Text(stringResource(R.string.upload_title)) }
}

/** The cover the track will get: the picked one, or else the one found in the audio file (D-093). */
@Composable
private fun CoverPreview(state: UploadUiState, onRemove: () -> Unit) {
    val cover = state.shownCover ?: return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.coverError == null) {
            AsyncImage(
                model = cover.uri,
                contentDescription = stringResource(R.string.upload_cover_preview),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(72.dp).clip(MaterialTheme.shapes.small),
            )
        }
        Column {
            if (state.cover == null) {
                Text(
                    stringResource(R.string.upload_cover_found),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            LinkButton(onClick = onRemove) { Text(stringResource(R.string.upload_remove_cover)) }
        }
    }
}

@Composable
private fun FileField(
    label: String,
    hint: String,
    file: PickedFile?,
    error: String?,
    action: String,
    onPick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton(onClick = onPick) { Text(action) }
            if (file != null) {
                Text(
                    listOfNotNull(file.name, file.sizeBytes?.let(::formatSize)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { ErrorMessage(it) }
    }
}

@Composable
internal fun stageLabel(job: UploadJob): String = when (job.stage) {
    UploadStage.Waiting -> stringResource(R.string.upload_waiting_to_start)
    UploadStage.Sending -> stringResource(R.string.upload_uploading, job.percent)
    UploadStage.Processing -> stringResource(R.string.upload_processing)
    UploadStage.Ready -> stringResource(R.string.upload_ready_to_publish)
    UploadStage.Published -> stringResource(R.string.track_published)
    UploadStage.Failed -> stringResource(R.string.upload_not_uploaded)
    UploadStage.NeedsTerms -> stringResource(R.string.upload_waiting_for_you_to_accept)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UploadCard(
    job: UploadJob,
    state: UploadUiState,
    viewModel: UploadViewModel,
    onOpenTrack: (String) -> Unit,
) {
    val isPublishing = job.id in state.publishing
    WatCard {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(job.form.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stageLabel(job), color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (job.stage) {
                UploadStage.Sending -> LinearProgressIndicator(progress = { job.percent / 100f }, Modifier.fillMaxWidth())
                UploadStage.Processing -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> Unit
            }
            if (job.stage == UploadStage.Failed) job.message?.let { ErrorMessage(it) }
            state.publishErrors[job.id]?.let { ErrorMessage(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (job.stage) {
                    UploadStage.Ready -> {
                        ActionButton(onClick = { viewModel.publish(job) }, enabled = !isPublishing) {
                            Text(if (isPublishing) stringResource(R.string.upload_publishing) else stringResource(R.string.track_publish))
                        }
                        job.trackId?.let { id -> SecondaryButton(onClick = { onOpenTrack(id) }) { Text(stringResource(R.string.track_list_open_track)) } }
                    }
                    UploadStage.Published -> job.trackId?.let { id ->
                        ActionButton(onClick = { onOpenTrack(id) }) { Text(stringResource(R.string.track_list_open_track)) }
                    }
                    UploadStage.Failed -> SecondaryButton(onClick = { viewModel.retry(job.id) }) { Text(stringResource(R.string.common_retry)) }
                    UploadStage.NeedsTerms -> ActionButton(onClick = { viewModel.onAcceptTerms(job.id) }) { Text(stringResource(R.string.upload_read_the_terms)) }
                    else -> Unit
                }
                LinkButton(onClick = { viewModel.dismiss(job.id) }, enabled = !isPublishing) {
                    Text(
                        when (job.stage) {
                            UploadStage.Ready, UploadStage.Published, UploadStage.Failed -> stringResource(R.string.upload_remove_from_this_list)
                            else -> stringResource(R.string.upload_cancel_upload)
                        },
                    )
                }
            }
        }
    }
}
