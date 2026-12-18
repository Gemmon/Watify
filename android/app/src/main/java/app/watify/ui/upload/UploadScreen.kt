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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.upload.ContentResolverFiles
import app.watify.data.upload.PickedFile
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadStage
import app.watify.ui.common.ActionButton
import app.watify.ui.common.Cover
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.RETRY
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.VisibilityChooser
import app.watify.ui.common.WatCard
import app.watify.ui.common.codePointLength
import app.watify.ui.common.formatSize
import app.watify.ui.menu.BackButton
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
        topBar = { TopAppBar(title = { Text("Upload") }, navigationIcon = { BackButton(onBack) }) },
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
                Text("Your uploads", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                state.uploads.forEach { job -> key(job.id) { UploadCard(job, state, viewModel, onOpenTrack) } }
                Text("New track", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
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
    FileField("Audio file", "Up to 200 MB and 20 minutes", state.audio, state.audioError, "Choose audio") {
        pickAudio(AUDIO_TYPES)
    }
    OutlinedTextField(
        value = state.title,
        onValueChange = viewModel::onTitleChange,
        label = { Text("Title") },
        singleLine = true,
        isError = state.titleError != null,
        supportingText = { Text(state.titleError ?: "${state.title.codePointLength()}/${UploadValidation.TITLE_MAX}") },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    FileField("Cover (optional)", "JPEG, PNG or WebP, up to 10 MB", state.cover, state.coverError, "Choose cover") {
        pickCover(UploadValidation.COVER_TYPES.toTypedArray())
    }
    if (state.cover != null) LinkButton(onClick = viewModel::onCoverRemoved) { Text("Remove cover") }
    OutlinedTextField(
        value = state.description,
        onValueChange = viewModel::onDescriptionChange,
        label = { Text("Description (optional)") },
        minLines = 3,
        isError = state.descriptionError != null,
        supportingText = state.descriptionError?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.tags,
        onValueChange = viewModel::onTagsChange,
        label = { Text("Tags (optional)") },
        singleLine = true,
        isError = state.tagsError != null,
        supportingText = { Text(state.tagsError ?: "Separate them with commas, at most ${UploadValidation.TAGS_MAX}") },
        modifier = Modifier.fillMaxWidth(),
    )
    VisibilityChooser(
        selected = state.visibility,
        onSelect = viewModel::onVisibilityChange,
        privateHint = "Only you can see and play a private track.",
    )
    ActionButton(onClick = viewModel::submit, modifier = Modifier.fillMaxWidth()) { Text("Upload") }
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

internal fun stageLabel(job: UploadJob): String = when (job.stage) {
    UploadStage.Waiting -> "Waiting to start"
    UploadStage.Sending -> "Uploading, ${job.percent}%"
    UploadStage.Processing -> "Processing"
    UploadStage.Ready -> "Ready to publish"
    UploadStage.Failed -> "Not uploaded"
    UploadStage.NeedsTerms -> "Waiting for you to accept the terms"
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
                            Text(if (isPublishing) "Publishing…" else "Publish")
                        }
                        job.trackId?.let { id -> SecondaryButton(onClick = { onOpenTrack(id) }) { Text("Open track") } }
                    }
                    UploadStage.Failed -> SecondaryButton(onClick = { viewModel.retry(job.id) }) { Text(RETRY) }
                    UploadStage.NeedsTerms -> ActionButton(onClick = { viewModel.onAcceptTerms(job.id) }) { Text("Read the terms") }
                    else -> Unit
                }
                LinkButton(onClick = { viewModel.dismiss(job.id) }, enabled = !isPublishing) {
                    Text(
                        when (job.stage) {
                            UploadStage.Ready, UploadStage.Failed -> "Remove from this list"
                            else -> "Cancel upload"
                        },
                    )
                }
            }
        }
    }
}
