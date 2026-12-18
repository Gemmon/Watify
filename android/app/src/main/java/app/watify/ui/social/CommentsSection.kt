package app.watify.ui.social

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.social.Comment
import app.watify.ui.common.ActionButton
import app.watify.ui.common.COMMENT_MAX
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.common.codePointLength
import app.watify.ui.common.formatDate
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.RowMoreMenu

/** Comments under a track, with one level of replies. Drawn inside the scrolling track screen. */
@Composable
fun CommentsSection(
    viewModel: CommentsViewModel,
    onOpenProfile: (String) -> Unit,
    onReport: (Comment) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val threads = state.threads
    WatCard(modifier) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.comments_comments),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            if (state.viewer == null) {
                SecondaryButton(onClick = viewModel::submit) { Text(stringResource(R.string.comments_log_in_to_comment)) }
            } else if (state.draft.target == CommentTarget.NewThread) {
                DraftForm(state.draft, stringResource(R.string.comments_your_comment), stringResource(R.string.comments_add_comment), viewModel)
            }
            when {
                threads.items.isEmpty() && threads.isLoading -> CircularProgressIndicator(Modifier.size(24.dp))
                threads.items.isEmpty() && threads.error != null -> {
                    ErrorMessage(threads.error)
                    SecondaryButton(onClick = viewModel::retry) { Text(stringResource(R.string.common_retry)) }
                }
                threads.items.isEmpty() -> Text(
                    stringResource(R.string.comments_no_comments_yet_be_the),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> threads.items.forEach { thread ->
                    key(thread.id) { Thread(thread, state, viewModel, onOpenProfile, onReport) }
                }
            }
            if (threads.items.isNotEmpty() && !threads.endReached) {
                threads.loadMoreError?.let { ErrorMessage(it) }
                SecondaryButton(onClick = viewModel::loadMore, enabled = !threads.isLoadingMore) {
                    Text(if (threads.isLoadingMore) stringResource(R.string.comments_loading) else stringResource(R.string.comments_show_older_comments))
                }
            }
        }
    }
    if (state.confirmDeleteId != null) {
        val hasReplies = threads.items.any { it.id == state.confirmDeleteId && it.replies.isNotEmpty() }
        ConfirmDialog(
            title = stringResource(R.string.comments_delete_this_comment),
            text = if (hasReplies) stringResource(R.string.comments_its_replies_go_with_it) else null,
            confirmLabel = stringResource(R.string.playlist_delete),
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::cancelDelete,
        )
    }
}

@Composable
private fun Thread(
    thread: Comment,
    state: CommentsUiState,
    viewModel: CommentsViewModel,
    onOpenProfile: (String) -> Unit,
    onReport: (Comment) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CommentItem(thread, state, viewModel, onOpenProfile, onReport)
            thread.replies.forEach { reply ->
                key(reply.id) {
                    Box(Modifier.padding(start = 24.dp)) {
                        CommentItem(reply, state, viewModel, onOpenProfile, onReport)
                    }
                }
            }
            val target = state.draft.target
            if (target is CommentTarget.Reply && target.threadId == thread.id) {
                DraftForm(state.draft, stringResource(R.string.comments_reply_to, target.toName), stringResource(R.string.comments_reply), viewModel)
            }
        }
    }
}

@Composable
private fun CommentItem(
    comment: Comment,
    state: CommentsUiState,
    viewModel: CommentsViewModel,
    onOpenProfile: (String) -> Unit,
    onReport: (Comment) -> Unit,
) {
    val draftTarget = state.draft.target
    val menu = buildList {
        if (state.canEdit(comment)) add(RowMenuItem(stringResource(R.string.playlist_edit), WatIcons.Edit) { viewModel.startEdit(comment) })
        if (state.canDelete(comment)) {
            add(RowMenuItem(stringResource(R.string.playlist_delete), WatIcons.Remove, enabled = state.deletingId == null, destructive = true) { viewModel.requestDelete(comment) })
        }
        if (state.canReport(comment)) add(RowMenuItem(stringResource(R.string.navigation_report), WatIcons.Report) { onReport(comment) })
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    comment.authorName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable(onClickLabel = stringResource(R.string.track_profile, comment.authorName), role = Role.Button) {
                            onOpenProfile(comment.authorId)
                        }
                        .padding(vertical = 8.dp),
                )
                Text(
                    if (comment.isEdited) stringResource(R.string.comments_edited_date, formatDate(comment.createdAtMillis))
                    else formatDate(comment.createdAtMillis),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            RowMoreMenu(stringResource(R.string.comments_comment_by, comment.authorName), menu)
        }
        if (draftTarget is CommentTarget.Edit && draftTarget.commentId == comment.id) {
            DraftForm(state.draft, stringResource(R.string.comments_edit_your_comment), stringResource(R.string.playlist_save), viewModel)
        } else {
            Text(comment.content, style = MaterialTheme.typography.bodyMedium)
            if (comment.isRemoved) {
                Text(
                    stringResource(R.string.comments_a_moderator_removed_this_comment),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.canReply(comment)) {
                LinkButton(onClick = { viewModel.startReply(comment) }) { Text(stringResource(R.string.comments_reply)) }
            }
        }
        state.deleteError?.let { (id, message) -> if (id == comment.id) ErrorMessage(message) }
    }
}

@Composable
private fun DraftForm(draft: CommentDraft, label: String, action: String, viewModel: CommentsViewModel) {
    val length = draft.text.codePointLength()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = draft.text,
            onValueChange = viewModel::onDraftChange,
            label = { Text(label) },
            enabled = !draft.isSending,
            isError = draft.error != null || length > COMMENT_MAX,
            minLines = 2,
            supportingText = { Text(stringResource(R.string.common_character_count, length, COMMENT_MAX)) },
            modifier = Modifier.fillMaxWidth(),
        )
        draft.error?.let { ErrorMessage(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(onClick = viewModel::submit, enabled = !draft.isSending) {
                Text(if (draft.isSending) stringResource(R.string.common_sending) else action)
            }
            if (draft.target != CommentTarget.NewThread) {
                LinkButton(onClick = viewModel::cancelDraft, enabled = !draft.isSending) { Text(stringResource(R.string.common_cancel)) }
            }
        }
    }
}
