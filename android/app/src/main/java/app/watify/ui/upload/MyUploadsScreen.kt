package app.watify.ui.upload

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.watify.R
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadStage
import app.watify.player.queue.ListenSource
import app.watify.ui.common.ActionButton
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.menu.MenuButton
import app.watify.ui.player.CurrentTrack
import app.watify.ui.player.currentTrack
import app.watify.ui.tracks.ListFooter
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.TrackListItem
import app.watify.ui.tracks.rowTapLabel
import app.watify.ui.tracks.trackMenuItems

/** Every track the signed-in user has uploaded, with its state (U10). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyUploadsScreen(
    viewModel: MyUploadsViewModel,
    actions: RowActions,
    onUpload: () -> Unit,
    onLogin: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val current = currentTrack(actions.player)
    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.pollPending() }
    }
    LoadMoreEffect(listState, state.list, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.uploads_title)) },
                navigationIcon = { MenuButton() },
                actions = {
                    IconButton(onClick = onUpload) {
                        Icon(WatIcons.Upload, contentDescription = stringResource(R.string.upload_title))
                    }
                },
            )
        },
    ) { padding ->
        if (state.isGuest) {
            CenteredMessage(
                stringResource(R.string.uploads_log_in),
                Modifier.fillMaxSize().padding(padding),
                stringResource(R.string.login_title),
                onLogin,
                WatIcons.Upload,
            )
            return@Scaffold
        }
        PullToRefreshBox(
            isRefreshing = state.list.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = listPadding(padding),
            ) {
                items(state.unlisted, key = { "job:" + it.id }) { job -> TransferCard(job, onUpload) }
                uploadItems(state, current, actions, viewModel, onUpload)
            }
        }
    }
    state.confirmDiscard?.let { track ->
        ConfirmDialog(
            title = stringResource(R.string.uploads_discard_confirm, track.title),
            text = stringResource(R.string.uploads_discard_explanation),
            confirmLabel = stringResource(R.string.uploads_discard),
            onConfirm = viewModel::confirmDiscard,
            onDismiss = viewModel::cancelDiscard,
        )
    }
}

private fun LazyListScope.uploadItems(
    state: MyUploadsUiState,
    current: CurrentTrack?,
    actions: RowActions,
    viewModel: MyUploadsViewModel,
    onUpload: () -> Unit,
) {
    val list = state.list
    when {
        list.items.isEmpty() && list.isLoading -> item(key = "loading") {
            LoadingBox(Modifier.fillParentMaxWidth().padding(vertical = 32.dp))
        }
        list.items.isEmpty() && list.error != null -> item(key = "fullError") {
            ErrorScreen(list.error, onRetry = viewModel::retry, modifier = Modifier.fillParentMaxWidth())
        }
        list.items.isEmpty() && list.endReached -> if (state.unlisted.isEmpty()) {
            item(key = "empty") {
                CenteredMessage(
                    stringResource(R.string.uploads_empty),
                    Modifier.fillParentMaxWidth(),
                    stringResource(R.string.upload_title),
                    onUpload,
                    WatIcons.Upload,
                )
            }
        }
        else -> {
            list.error?.let { error ->
                item(key = "error") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) }
            }
            val playable = list.items.filter { it.isPlayable }
            itemsIndexed(list.items, key = { _, track -> track.id }) { index, track ->
                UploadedTrackRow(
                    track, state, playable, current, actions, viewModel, onUpload,
                    isFirst = index == 0,
                    isLast = index == list.items.lastIndex,
                )
            }
            item(key = "footer") { ListFooter(list, onRetry = viewModel::loadMore) }
        }
    }
}

/**
 * A tap plays a track that can be played, as in every other list; a draft this device is filling leads to
 * the upload screen, which can repeat or stop it, and anything else to its own screen.
 */
@Composable
private fun UploadedTrackRow(
    track: Track,
    state: MyUploadsUiState,
    playable: List<Track>,
    current: CurrentTrack?,
    actions: RowActions,
    viewModel: MyUploadsViewModel,
    onUpload: () -> Unit,
    isFirst: Boolean,
    isLast: Boolean,
) {
    val player = actions.player
    val job = state.jobOf(track)
    val isBusy = track.id in state.busy
    val isCurrent = current?.id == track.id
    val plays = track.isPlayable && player != null
    TrackListItem(
        track,
        onClick = {
            when {
                job != null -> onUpload()
                plays -> player?.onRowTap(
                    playable, playable.indexOfFirst { it.id == track.id }, ListenSource.TRACK, openPlayer = actions.onOpenTrack,
                )
                else -> actions.onOpenTrack(track.id)
            }
        },
        onClickLabel = when {
            job != null -> stringResource(R.string.upload_title)
            plays -> stringResource(rowTapLabel(isCurrent))
            else -> stringResource(R.string.track_list_open_track)
        },
        isCurrent = isCurrent,
        isPlaying = isCurrent && current?.isPlaying == true,
        menuItems = uploadMenuItems(track, actions, isBusy, onDiscard = { viewModel.requestDiscard(track) }),
        isFirst = isFirst,
        isLast = isLast,
        detail = if (job != null) stageLabel(job) else stringResource(trackStatusLabel(track.status)),
    ) {
        UploadedTrackFooter(track, job, state.errors[track.id], isBusy, onPublish = { viewModel.publish(track) })
    }
}

@Composable
private fun uploadMenuItems(
    track: Track,
    actions: RowActions,
    isBusy: Boolean,
    onDiscard: () -> Unit,
): List<RowMenuItem> {
    if (track.isPlayable) {
        return trackMenuItems(
            track,
            actions.onOpenTrack,
            onEnqueue = actions.player?.let { p -> { t -> p.enqueue(t, ListenSource.TRACK) } },
            onAddToPlaylist = actions.onAddToPlaylist,
            onOpenProfile = null,
        )
    }
    val open = RowMenuItem(stringResource(R.string.track_list_open_track), Icons.Default.Info) { actions.onOpenTrack(track.id) }
    if (track.status != TrackStatus.Draft) return listOf(open)
    return listOf(
        open,
        RowMenuItem(
            stringResource(R.string.uploads_discard), WatIcons.Remove,
            enabled = !isBusy, dividerBefore = true, destructive = true, onClick = onDiscard,
        ),
    )
}

/** How far the upload is, why the track stopped, and the button that publishes it; often nothing. */
@Composable
private fun UploadedTrackFooter(track: Track, job: UploadJob?, error: String?, isBusy: Boolean, onPublish: () -> Unit) {
    val reason = uploadReason(track)
    val isReady = track.status == TrackStatus.Ready
    val failure = job?.takeIf { it.stage == UploadStage.Failed }?.message
    val isSending = job?.stage == UploadStage.Sending
    if (reason == null && !isReady && failure == null && !isSending && error == null) return
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isSending) LinearProgressIndicator(progress = { (job?.percent ?: 0) / 100f }, Modifier.fillMaxWidth())
        reason?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        failure?.let { ErrorMessage(it) }
        error?.let { ErrorMessage(it) }
        if (isReady) {
            ActionButton(onClick = onPublish, enabled = !isBusy) {
                Text(stringResource(if (isBusy) R.string.upload_publishing else R.string.track_publish))
            }
        }
    }
}

/** An upload of this device that has no track in the list yet; the upload screen has its buttons. */
@Composable
private fun TransferCard(job: UploadJob, onOpen: () -> Unit) {
    WatCard(
        Modifier
            .padding(bottom = 8.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClickLabel = stringResource(R.string.upload_title), onClick = onOpen),
        contentPadding = PaddingValues(12.dp),
    ) {
        Text(job.form.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            stageLabel(job),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        if (job.stage == UploadStage.Sending) {
            LinearProgressIndicator(progress = { job.percent / 100f }, Modifier.fillMaxWidth())
        }
    }
}

@StringRes
internal fun trackStatusLabel(status: TrackStatus): Int = when (status) {
    TrackStatus.Draft -> R.string.uploads_draft
    TrackStatus.Uploaded -> R.string.uploads_waiting_for_processing
    TrackStatus.Processing -> R.string.upload_processing
    TrackStatus.Ready -> R.string.upload_ready_to_publish
    TrackStatus.Published -> R.string.track_published
    TrackStatus.Rejected -> R.string.uploads_rejected
    TrackStatus.Failed -> R.string.uploads_failed
    TrackStatus.HeldForReview -> R.string.uploads_held_for_review
    TrackStatus.Removed -> R.string.uploads_removed
}

/** Why the track stopped, in the user's words; null for a track nothing stopped. */
@StringRes
internal fun uploadReason(track: Track): Int? = when (track.status) {
    TrackStatus.Rejected, TrackStatus.Failed, TrackStatus.HeldForReview, TrackStatus.Removed ->
        REASONS[track.statusReason] ?: when (track.status) {
            TrackStatus.Rejected -> R.string.upload_rejected
            TrackStatus.HeldForReview -> R.string.upload_held
            TrackStatus.Removed -> R.string.upload_removed
            else -> R.string.upload_processing_failed
        }
    else -> null
}

private val REASONS = mapOf(
    "too_large" to R.string.upload_too_large,
    "not_audio" to R.string.upload_not_audio,
    "too_long" to R.string.upload_too_long,
    "duplicate" to R.string.uploads_duplicate,
)
