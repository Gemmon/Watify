package app.watify.ui.social

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.recordings.Recording
import app.watify.data.social.LikesRepository
import app.watify.ui.common.SocialEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LikeUiState(
    /** false, gdy sesja ≠ LoggedIn. */
    val liked: Boolean = false,
    val count: Int = 0,
    val isPending: Boolean = false,
    val error: String? = null,
)

/** Polubienie z optymistyczną aktualizacją — LK w docs/mobile-spec.md. */
class LikeViewModel(
    private val recordingId: String,
    private val likes: LikesRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LikeUiState())
    val uiState: StateFlow<LikeUiState> = _uiState.asStateFlow()

    private val _effects = Channel<SocialEffect>(Channel.BUFFERED)
    val effects: Flow<SocialEffect> = _effects.receiveAsFlow()

    /**
     * Ostatni znany stan z serwera (`likedByMe` jak w nagraniu: null = widok gościa). Z niego
     * wyliczamy `liked` przy zmianie sesji, bo dla gościa `liked` jest zawsze false (LK2).
     */
    private var knownLikedByMe: Boolean? = null

    init {
        // Reagujemy tylko na zmianę „zalogowany / nie”, żeby spóźniona pierwsza emisja nie nadpisała
        // stanu optymistycznego.
        var wasLoggedIn = isLoggedIn()
        viewModelScope.launch {
            account.session.collect { session ->
                val loggedIn = session is SessionState.LoggedIn
                if (loggedIn != wasLoggedIn) {
                    wasLoggedIn = loggedIn
                    _uiState.update { it.copy(liked = loggedIn && knownLikedByMe == true) }
                }
            }
        }
    }

    fun onRecording(recording: Recording) {
        // LK11–LK12: nowe dane zastępują stan; trwające żądanie i tak ustawi go po odpowiedzi.
        knownLikedByMe = recording.likedByMe
        _uiState.update {
            it.copy(liked = isLoggedIn() && recording.likedByMe == true, count = recording.likeCount, error = null)
        }
    }

    fun toggle() {
        when (account.session.value) {
            SessionState.Loading -> return // LK5
            SessionState.Guest -> {
                _effects.trySend(SocialEffect.RequireLogin) // LK4
                return
            }
            is SessionState.LoggedIn -> Unit
        }
        val before = _uiState.value
        if (before.isPending) return // LK10
        val next = !before.liked
        // LK6–LK8: od razu nowy stan; licznik nigdy ujemny.
        _uiState.update {
            it.copy(
                liked = next,
                count = (before.count + if (next) 1 else -1).coerceAtLeast(0),
                isPending = true,
                error = null,
            )
        }
        viewModelScope.launch {
            val result = if (next) likes.like(recordingId) else likes.unlike(recordingId)
            when (result) {
                is ApiResult.Success -> {
                    knownLikedByMe = result.value.likedByMe
                    _uiState.update {
                        it.copy(
                            liked = isLoggedIn() && result.value.likedByMe,
                            count = result.value.likeCount,
                            isPending = false,
                        )
                    }
                }
                // LK9: wycofanie do stanu sprzed kliknięcia.
                is ApiResult.Failure -> {
                    knownLikedByMe = before.liked
                    _uiState.update {
                        it.copy(
                            liked = isLoggedIn() && before.liked,
                            count = before.count,
                            isPending = false,
                            error = translator.translate(result.failure),
                        )
                    }
                }
            }
        }
    }

    private fun isLoggedIn(): Boolean = account.session.value is SessionState.LoggedIn
}
