package app.watify.ui.social

import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.PaddingValues
import app.watify.ui.common.WatCard
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.LinkButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.social.Comment
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.formatDate

/**
 * Komentarze: formularz, lista od najnowszych, „Pokaż starsze”, usuwanie własnych z potwierdzeniem.
 * Rysowane w przewijanej kolumnie szczegółów — bez własnej listy leniwej.
 */
@Composable
fun CommentsSection(
    viewModel: CommentsViewModel,
    modifier: Modifier = Modifier,
    /** Profil autora komentarza (ProfileRoute). */
    onOpenProfile: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listError = state.error
    val loaded = !state.isLoading && listError == null

    WatCard(modifier) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (loaded) "Komentarze (${state.total})" else "Komentarze",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )

        if (state.currentUserId != null) {
            CommentForm(state, loaded, viewModel::onDraftChange, viewModel::submit)
        } else {
            // Gość (albo sesja jeszcze się wczytuje — wtedy VM ignoruje akcję).
            SecondaryButton(onClick = viewModel::submit) { Text("Zaloguj się, aby skomentować") }
        }

        when {
            state.isLoading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text("Ładowanie komentarzy…", style = MaterialTheme.typography.bodyMedium)
            }
            listError != null -> {
                ErrorMessage(listError)
                SecondaryButton(onClick = viewModel::retry) { Text("Spróbuj ponownie") }
            }
            state.items.isEmpty() -> Text(
                "Brak komentarzy. Bądź pierwszy!",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> state.items.forEach { comment ->
                CommentItem(
                    comment = comment,
                    showDelete = state.canDelete(comment),
                    isDeleting = state.deletingId == comment.id,
                    deleteEnabled = state.deletingId == null,
                    error = state.deleteError?.takeIf { it.commentId == comment.id }?.message,
                    onDelete = { viewModel.requestDelete(comment.id) },
                    onOpenProfile = onOpenProfile,
                )
            }
        }

        if (state.canLoadMore) {
            state.loadMoreError?.let { ErrorMessage(it) }
            SecondaryButton(onClick = viewModel::loadMore, enabled = !state.isLoadingMore) {
                Text(if (state.isLoadingMore) "Wczytywanie…" else "Pokaż starsze")
            }
        }
    }
    }

    if (state.confirmDeleteId != null) {
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Usunąć komentarz?") },
            confirmButton = { LinkButton(onClick = viewModel::confirmDelete) { Text("Usuń") } },
            dismissButton = { LinkButton(onClick = viewModel::cancelDelete) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun CommentForm(
    state: CommentsUiState,
    loaded: Boolean,
    onDraftChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val length = state.draft.codePointCount(0, state.draft.length)
    val tooLong = length > CommentsViewModel.MAX_LENGTH
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = onDraftChange,
            label = { Text("Twój komentarz") },
            placeholder = { Text("Napisz, co myślisz o nagraniu…") },
            enabled = !state.isSending,
            isError = state.draftError != null || tooLong,
            minLines = 3,
            supportingText = {
                Text(
                    "$length/${CommentsViewModel.MAX_LENGTH} znaków",
                    modifier = Modifier.semantics {
                        contentDescription = "$length z ${CommentsViewModel.MAX_LENGTH} znaków"
                    },
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        state.draftError?.let { ErrorMessage(it) }
        state.sendError?.let { ErrorMessage(it) }
        Button(onClick = onSubmit, enabled = loaded && !state.isSending) {
            Text(if (state.isSending) "Wysyłanie…" else "Dodaj komentarz")
        }
    }
}

@Composable
private fun CommentItem(
    comment: Comment,
    showDelete: Boolean,
    isDeleting: Boolean,
    deleteEnabled: Boolean,
    error: String?,
    onDelete: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        comment.authorName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(
                                enabled = comment.authorId.isNotEmpty(),
                                onClickLabel = "Profil: ${comment.authorName}",
                                role = Role.Button,
                            ) { onOpenProfile(comment.authorId) },
                    )
                    Text(
                        formatDate(comment.createdAtMillis),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (showDelete) {
                    LinkButton(
                        onClick = onDelete,
                        enabled = deleteEnabled,
                        modifier = Modifier.semantics {
                            contentDescription = if (isDeleting) "Usuwanie komentarza" else "Usuń komentarz"
                        },
                    ) {
                        Text(if (isDeleting) "Usuwanie…" else "Usuń")
                    }
                }
            }
            Text(comment.content, style = MaterialTheme.typography.bodyMedium)
            error?.let { ErrorMessage(it) }
        }
    }
}
