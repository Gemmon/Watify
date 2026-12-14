package app.watify.ui.social

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.social.Comment
import app.watify.data.social.CommentsRepository
import app.watify.ui.common.SocialEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CommentError(val commentId: String, val message: String)

data class CommentsUiState(
    /** Od najnowszych. */
    val items: List<Comment> = emptyList(),
    val total: Int = 0,
    /** Pierwsze ładowanie / retry(). */
    val isLoading: Boolean = false,
    /** Błąd pierwszego ładowania / retry(). */
    val error: String? = null,
    val isLoadingMore: Boolean = false,
    val loadMoreError: String? = null,
    val draft: String = "",
    /** Walidacja lokalna treści. */
    val draftError: String? = null,
    /** Błąd z API przy dodawaniu. */
    val sendError: String? = null,
    val isSending: Boolean = false,
    /** Id zalogowanego; null = gość / Loading. */
    val currentUserId: String? = null,
    /** Komentarz czekający na potwierdzenie usunięcia. */
    val confirmDeleteId: String? = null,
    /** Trwa usuwanie tego komentarza. */
    val deletingId: String? = null,
    val deleteError: CommentError? = null,
    /** Etap 5: LoggedIn(user) → user.isAdmin (CA). */
    val currentUserIsAdmin: Boolean = false,
) {
    val canLoadMore: Boolean get() = !isLoading && error == null && items.size < total

    fun isOwn(comment: Comment): Boolean = currentUserId != null && comment.authorId == currentUserId

    /** Własny albo — dla administratora — dowolny (CA1–CA2). */
    fun canDelete(comment: Comment): Boolean = isOwn(comment) || (currentUserId != null && currentUserIsAdmin)
}

/** Komentarze nagrania — CM w docs/mobile-spec.md. */
class CommentsViewModel(
    private val recordingId: String,
    private val comments: CommentsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val pageSize: Int = 20,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        CommentsUiState(
            currentUserId = userIdOf(account.session.value),
            currentUserIsAdmin = (account.session.value as? SessionState.LoggedIn)?.user?.isAdmin == true,
        ),
    )
    val uiState: StateFlow<CommentsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<SocialEffect>(Channel.BUFFERED)
    val effects: Flow<SocialEffect> = _effects.receiveAsFlow()

    init {
        // CM18, CA1–CA2: currentUserId i currentUserIsAdmin śledzą sesję; szkic zostaje. Po zmianie użytkownika potwierdzenie
        // usunięcia (dotyczące komentarza poprzedniego) traci sens.
        viewModelScope.launch {
            account.session.collect { session ->
                val userId = userIdOf(session)
                val isAdmin = (session as? SessionState.LoggedIn)?.user?.isAdmin == true
                _uiState.update {
                    when {
                        it.currentUserId != userId ->
                            it.copy(currentUserId = userId, currentUserIsAdmin = isAdmin, confirmDeleteId = null)
                        it.currentUserIsAdmin != isAdmin -> {
                            // CA5: po utracie uprawnień potwierdzenie cudzego komentarza znika.
                            val next = it.copy(currentUserIsAdmin = isAdmin)
                            val pending = next.items.firstOrNull { c -> c.id == next.confirmDeleteId }
                            if (pending != null && !next.canDelete(pending)) next.copy(confirmDeleteId = null) else next
                        }
                        else -> it
                    }
                }
            }
        }
        loadFirstPage()
    }

    fun retry() {
        val s = _uiState.value
        // CM5: ponowienie po błędzie pierwszego ładowania.
        if (s.isLoading || s.error == null) return
        loadFirstPage()
    }

    fun loadMore() {
        val s = _uiState.value
        // CM7
        if (!s.canLoadMore || s.isLoadingMore) return
        // CM8: kolejna próba czyści błąd i woła ten sam offset (= liczba elementów na ekranie).
        val offset = s.items.size
        _uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
        viewModelScope.launch {
            when (val result = comments.list(recordingId, pageSize, offset)) {
                is ApiResult.Success -> _uiState.update { state ->
                    // CM9: pomijamy elementy już obecne.
                    val known = state.items.mapTo(HashSet()) { it.id }
                    state.copy(
                        items = state.items + result.value.items.filter { known.add(it.id) },
                        total = result.value.total,
                        isLoadingMore = false,
                    )
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isLoadingMore = false, loadMoreError = translator.translate(result.failure))
                }
            }
        }
    }

    fun onDraftChange(text: String) {
        _uiState.update { it.copy(draft = text, draftError = null, sendError = null) }
    }

    fun submit() {
        // Najpierw sesja: przycisk „Zaloguj się, aby skomentować” woła submit() także wtedy,
        // gdy lista się nie wczytała (CM11–CM12).
        when (account.session.value) {
            SessionState.Loading -> return
            SessionState.Guest -> {
                _effects.trySend(SocialEffect.RequireLogin)
                return
            }
            is SessionState.LoggedIn -> Unit
        }
        val s = _uiState.value
        if (s.isSending || s.isLoading || s.error != null) return // CM17
        val content = s.draft.trim()
        val draftError = when {
            content.isEmpty() -> EMPTY_ERROR
            content.codePointCount(0, content.length) > MAX_LENGTH -> TOO_LONG_ERROR
            else -> null
        }
        if (draftError != null) {
            _uiState.update { it.copy(draftError = draftError) }
            return
        }
        _uiState.update { it.copy(isSending = true, sendError = null, draftError = null) }
        viewModelScope.launch {
            when (val result = comments.add(recordingId, content)) {
                is ApiResult.Success -> _uiState.update { state ->
                    val added = result.value
                    state.copy(
                        items = listOf(added) + state.items.filter { it.id != added.id },
                        total = state.total + 1,
                        draft = "",
                        isSending = false,
                    )
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSending = false, sendError = translator.translate(result.failure))
                }
            }
        }
    }

    fun requestDelete(commentId: String) {
        val s = _uiState.value
        if (s.deletingId != null) return // CM25
        val comment = s.items.firstOrNull { it.id == commentId } ?: return // CM20
        if (!s.canDelete(comment)) return // CA1–CA3
        _uiState.update { it.copy(confirmDeleteId = commentId, deleteError = null) } // CM19
    }

    fun cancelDelete() {
        _uiState.update { it.copy(confirmDeleteId = null) } // CM21
    }

    fun confirmDelete() {
        val s = _uiState.value
        val id = s.confirmDeleteId ?: return // CM25
        if (s.deletingId != null) return
        _uiState.update { it.copy(confirmDeleteId = null, deletingId = id, deleteError = null) }
        viewModelScope.launch {
            val result = comments.delete(id)
            val gone = result is ApiResult.Success ||
                (result is ApiResult.Failure && (result.failure as? ApiFailure.Http)?.status == 404) // CM23
            if (gone) {
                _uiState.update { state ->
                    val present = state.items.any { it.id == id }
                    state.copy(
                        items = state.items.filter { it.id != id },
                        total = if (present) (state.total - 1).coerceAtLeast(0) else state.total,
                        deletingId = null,
                    )
                }
            } else {
                val failure = (result as ApiResult.Failure).failure
                _uiState.update {
                    it.copy(deletingId = null, deleteError = CommentError(id, translator.translate(failure))) // CM24
                }
            }
        }
    }

    /** Pierwsza strona (CM1–CM5). */
    private fun loadFirstPage() {
        _uiState.update { it.copy(isLoading = true, error = null, loadMoreError = null) }
        viewModelScope.launch {
            when (val result = comments.list(recordingId, pageSize, 0)) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(
                        items = result.value.items.distinctBy { c -> c.id },
                        total = result.value.total,
                        isLoading = false,
                    )
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isLoading = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    companion object {
        const val MAX_LENGTH = 1000
        const val EMPTY_ERROR = "Komentarz nie może być pusty"
        const val TOO_LONG_ERROR = "Komentarz może mieć najwyżej $MAX_LENGTH znaków"

        private fun userIdOf(session: SessionState): String? = (session as? SessionState.LoggedIn)?.user?.id
    }
}
