package app.watify.ui.social

import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.session.User
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.safety.SafetyRepository
import app.watify.data.social.Comment
import app.watify.data.social.CommentsRepository
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import app.watify.ui.common.SocialEffect
import app.watify.ui.common.canDeleteComment
import app.watify.ui.common.canEditComment
import app.watify.ui.common.checkComment
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Writing under a track: a new thread, a reply in a thread, or a change of an own comment. */
sealed interface CommentTarget {
    data object NewThread : CommentTarget

    /** [threadId] is always a first-level comment (C1). */
    data class Reply(val threadId: String, val toName: String) : CommentTarget
    data class Edit(val commentId: String) : CommentTarget
}

data class CommentDraft(
    val target: CommentTarget = CommentTarget.NewThread,
    val text: String = "",
    val error: String? = null,
    val isSending: Boolean = false,
)

data class CommentsUiState(
    val threads: PagedState<Comment> = PagedState(isLoading = true),
    val viewer: User? = null,
    val trackOwnerId: String? = null,
    val draft: CommentDraft = CommentDraft(),
    val confirmDeleteId: String? = null,
    val deletingId: String? = null,
    /** Failure of deleting, with the comment it belongs to. */
    val deleteError: Pair<String, String>? = null,
) {
    fun canEdit(comment: Comment): Boolean = canEditComment(viewer, comment)
    fun canDelete(comment: Comment): Boolean = canDeleteComment(viewer, comment, trackOwnerId)
    fun canReply(comment: Comment): Boolean = viewer != null && !comment.isRemoved
    fun canReport(comment: Comment): Boolean = viewer != null && viewer.id != comment.authorId
}

/** The comments of one track: rules C in docs/mobile/android-contract.md. */
class CommentsViewModel(
    private val trackId: String,
    private val comments: CommentsRepository,
    private val account: AccountRepository,
    private val safety: SafetyRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(CommentsUiState())
    val uiState: StateFlow<CommentsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<SocialEffect>(Channel.BUFFERED)
    val effects: Flow<SocialEffect> = _effects.receiveAsFlow()

    private val pager = Pager(
        viewModelScope, translator, key = Comment::id,
        onChange = { list -> _uiState.update { it.copy(threads = list) } },
    ) { cursor -> comments.list(trackId, cursor = cursor) }

    private var sessionKnown = false

    init {
        pager.start()
        viewModelScope.launch {
            account.session.collect { session ->
                if (session is SessionState.Loading) return@collect
                val viewer = (session as? SessionState.LoggedIn)?.user
                val changed = sessionKnown && viewer?.id != _uiState.value.viewer?.id
                sessionKnown = true
                _uiState.update {
                    it.copy(viewer = viewer, confirmDeleteId = it.confirmDeleteId.takeIf { !changed })
                }
                // Who is blocked depends on the viewer.
                if (changed) pager.refresh()
            }
        }
        viewModelScope.launch { safety.justBlocked.collect { blocked -> pager.edit { it.without(blocked) } } }
    }

    /** The owner of the track may delete every comment under it (C2). */
    fun onTrackOwner(ownerId: String) = _uiState.update { it.copy(trackOwnerId = ownerId) }

    fun retry() = pager.retry()
    fun loadMore() = pager.loadMore()

    // --- Writing ---

    fun onDraftChange(text: String) = editDraft { it.copy(text = text, error = null) }

    fun startReply(comment: Comment) {
        if (_uiState.value.draft.isSending || !_uiState.value.canReply(comment)) return
        // A reply to a reply goes to its thread.
        editDraft { CommentDraft(CommentTarget.Reply(comment.parentId ?: comment.id, comment.authorName)) }
    }

    fun startEdit(comment: Comment) {
        if (_uiState.value.draft.isSending || !_uiState.value.canEdit(comment)) return
        editDraft { CommentDraft(CommentTarget.Edit(comment.id), comment.content) }
    }

    /** Back to writing a new comment. */
    fun cancelDraft() {
        if (!_uiState.value.draft.isSending) editDraft { CommentDraft() }
    }

    fun submit() {
        when (account.session.value) {
            SessionState.Loading -> return
            SessionState.Guest -> {
                _effects.trySend(SocialEffect.RequireLogin)
                return
            }
            is SessionState.LoggedIn -> Unit
        }
        val draft = _uiState.value.draft
        if (draft.isSending) return
        val text = when (val check = checkComment(draft.text)) {
            is FieldCheck.Invalid -> {
                editDraft { it.copy(error = check.message.resolve(translator)) }
                return
            }
            is FieldCheck.Ok -> check.value
        }
        editDraft { it.copy(isSending = true, error = null) }
        viewModelScope.launch {
            val result = when (val target = draft.target) {
                CommentTarget.NewThread -> comments.add(trackId, text)
                is CommentTarget.Reply -> comments.add(trackId, text, target.threadId)
                is CommentTarget.Edit -> comments.edit(target.commentId, text)
            }
            when (result) {
                is ApiResult.Success -> {
                    pager.edit { it.with(draft.target, result.value) }
                    editDraft { CommentDraft() }
                }
                is ApiResult.Failure -> editDraft {
                    it.copy(isSending = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun editDraft(change: (CommentDraft) -> CommentDraft) =
        _uiState.update { it.copy(draft = change(it.draft)) }

    // --- Deleting ---

    fun requestDelete(comment: Comment) {
        val s = _uiState.value
        if (s.deletingId != null || !s.canDelete(comment)) return
        _uiState.update { it.copy(confirmDeleteId = comment.id, deleteError = null) }
    }

    fun cancelDelete() = _uiState.update { it.copy(confirmDeleteId = null) }

    fun confirmDelete() {
        val id = _uiState.value.confirmDeleteId ?: return
        _uiState.update { it.copy(confirmDeleteId = null, deletingId = id, deleteError = null) }
        viewModelScope.launch {
            val failure = (comments.delete(id) as? ApiResult.Failure)?.failure
            val isGone = failure == null || (failure as? ApiFailure.Http)?.status == 404
            if (isGone) pager.edit { it.without(id) }
            _uiState.update {
                it.copy(
                    deletingId = null,
                    deleteError = if (isGone) null else failure?.let { f -> id to translator.translate(f) },
                )
            }
        }
    }
}

private fun List<Comment>.with(target: CommentTarget, comment: Comment): List<Comment> = when (target) {
    CommentTarget.NewThread -> listOf(comment) + this
    is CommentTarget.Reply -> map {
        if (it.id == target.threadId) it.copy(replies = it.replies + comment) else it
    }
    is CommentTarget.Edit -> map { thread ->
        // The answer carries no replies, so the loaded ones stay.
        if (thread.id == comment.id) {
            comment.copy(replies = thread.replies)
        } else {
            thread.copy(replies = thread.replies.map { if (it.id == comment.id) comment else it })
        }
    }
}

/** Deleting a first-level comment takes its replies with it. */
private fun List<Comment>.without(id: String): List<Comment> =
    filter { it.id != id }.map { thread -> thread.copy(replies = thread.replies.filter { it.id != id }) }

private fun List<Comment>.without(authors: Set<String>): List<Comment> =
    if (authors.isEmpty()) this
    else filter { it.authorId !in authors }
        .map { thread -> thread.copy(replies = thread.replies.filter { it.authorId !in authors }) }
