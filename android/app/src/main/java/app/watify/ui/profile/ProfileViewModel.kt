package app.watify.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.users.UserProfile
import app.watify.data.users.UsersRepository
import app.watify.ui.recordings.RecordingsPager
import app.watify.ui.recordings.RecordingsUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    /** Pierwsze ładowanie profilu / retry(). */
    val isLoading: Boolean = true,
    val profile: UserProfile? = null,
    val notFound: Boolean = false,
    /** Błąd ładowania profilu (poza 404). */
    val error: String? = null,
    /** Zalogowany oglądający własny profil. */
    val isOwn: Boolean = false,
    val recordings: RecordingsUiState = RecordingsUiState(),
)

/** Profil twórcy — PF w docs/mobile-spec.md. */
class ProfileViewModel(
    private val userId: String,
    private val users: UsersRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val pageSize: Int = 20,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ProfileUiState(isOwn = isOwn(account.session.value)))
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    /** Nagrania — stronicowanie jak LS (PF6); stan przenoszony synchronicznie do [uiState]. */
    private val pager = RecordingsPager(
        scope = viewModelScope,
        translator = translator,
        pageSize = pageSize,
        onChange = { recordings -> _uiState.update { it.copy(recordings = recordings) } },
    ) { limit, offset -> users.recordings(userId, limit, offset) }

    private var profileJob: Job? = null

    /** PF8: ostatnio znany oglądający (id albo null = gość); [sessionKnown] = false przed pierwszym stanem. */
    private var sessionKnown = false
    private var viewerId: String? = null

    init {
        loadProfile(refreshing = false) // PF1
        pager.start()
        viewModelScope.launch {
            account.session.collect { session -> onSession(session) }
        }
    }

    /** PF9–PF10: profil (bez `isLoading`) + pierwsza strona nagrań (`isRefreshing`). */
    fun refresh() {
        val s = _uiState.value
        if (profileJob?.isActive != true && !s.isLoading) loadProfile(refreshing = true)
        pager.refresh()
    }

    /** PF5: tylko po błędzie profilu; przy okazji ponawia nagrania, jeśli też skończyły się błędem. */
    fun retry() {
        val s = _uiState.value
        if (s.error == null || s.isLoading || profileJob?.isActive == true) return
        loadProfile(refreshing = false)
        val r = s.recordings
        if (r.error != null) {
            if (r.items.isEmpty()) pager.retry() else pager.refresh()
        }
    }

    fun loadMore() = pager.loadMore()

    private fun onSession(session: SessionState) {
        _uiState.update { it.copy(isOwn = isOwn(session)) } // PF7
        if (session is SessionState.Loading) return
        val id = (session as? SessionState.LoggedIn)?.user?.id
        val changed = sessionKnown && id != viewerId
        sessionKnown = true
        viewerId = id
        // PF8: inny oglądający — inna lista (właściciel widzi też niepubliczne); profil bez zmian.
        if (changed) pager.refresh()
    }

    private fun isOwn(session: SessionState): Boolean =
        session is SessionState.LoggedIn && session.user.id == userId

    private fun loadProfile(refreshing: Boolean) {
        if (!refreshing) _uiState.update { it.copy(isLoading = true, error = null, notFound = false) }
        profileJob = viewModelScope.launch {
            when (val result = users.profile(userId)) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(isLoading = false, profile = result.value, notFound = false, error = null) // PF2
                }
                is ApiResult.Failure -> {
                    val failure = result.failure
                    _uiState.update {
                        if (failure is ApiFailure.Http && failure.status == 404) {
                            it.copy(isLoading = false, notFound = true, error = null) // PF3
                        } else {
                            // PF4; przy odświeżeniu (PF9) profil zostaje na ekranie.
                            it.copy(isLoading = false, error = translator.translate(failure))
                        }
                    }
                }
            }
        }
    }
}
