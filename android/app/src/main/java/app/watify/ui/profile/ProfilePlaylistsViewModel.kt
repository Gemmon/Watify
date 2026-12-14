package app.watify.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.PlaylistSummary
import app.watify.data.playlists.PlaylistsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfilePlaylistsUiState(
    val isLoading: Boolean = true,
    val items: List<PlaylistSummary> = emptyList(),
    val total: Int = 0,
    val error: String? = null,
    /** LoggedIn i user.id == userId. */
    val isOwn: Boolean = false,
) {
    /** total > items.size — dopisek, że pokazano tylko najnowsze. */
    val truncated: Boolean get() = total > items.size
}

/** Najwięcej playlist pobieranych na profil (limit API na stronę) — jak web. */
private const val PROFILE_PLAYLISTS_LIMIT = 100

/** Sekcja „Playlisty” na profilu — PP w docs/mobile-spec.md. */
class ProfilePlaylistsViewModel(
    private val userId: String,
    private val playlists: PlaylistsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ProfilePlaylistsUiState(isOwn = isOwn(account.session.value)))
    val uiState: StateFlow<ProfilePlaylistsUiState> = _uiState.asStateFlow()

    private var job: Job? = null

    /** PP5: ostatnio znany oglądający (id albo null = gość); [sessionKnown] = false przed pierwszym stanem. */
    private var sessionKnown = false
    private var viewerId: String? = null

    init {
        load(initial = true) // PP1: od razu, niezależnie od sesji
        viewModelScope.launch {
            account.session.collect { session -> onSession(session) }
        }
    }

    /** PP6: ponowne żądanie bez `isLoading`; w trakcie ładowania — ignorowane. */
    fun refresh() {
        if (job?.isActive == true) return
        load(initial = false)
    }

    /** PP3: tylko po błędzie. */
    fun retry() {
        val s = _uiState.value
        if (s.error == null || job?.isActive == true) return
        load(initial = true)
    }

    private fun onSession(session: SessionState) {
        _uiState.update { it.copy(isOwn = isOwn(session)) } // PP4
        if (session is SessionState.Loading) return
        val id = (session as? SessionState.LoggedIn)?.user?.id
        val changed = sessionKnown && id != viewerId
        sessionKnown = true
        viewerId = id
        // PP5: inny oglądający — inna lista (właściciel widzi też niepubliczne); jak refresh().
        if (changed) refresh()
    }

    private fun isOwn(session: SessionState): Boolean =
        session is SessionState.LoggedIn && session.user.id == userId

    private fun load(initial: Boolean) {
        if (initial) _uiState.update { it.copy(isLoading = true, error = null) }
        job = viewModelScope.launch {
            when (val result = playlists.listForUser(userId, PROFILE_PLAYLISTS_LIMIT, 0, null)) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(isLoading = false, items = result.value.items, total = result.value.total, error = null) // PP2
                }
                // PP3 / PP6: elementy zostają.
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isLoading = false, error = translator.translate(result.failure))
                }
            }
        }
    }
}
