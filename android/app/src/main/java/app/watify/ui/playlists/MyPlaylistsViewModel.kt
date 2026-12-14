package app.watify.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.PlaylistPage
import app.watify.data.playlists.PlaylistSummary
import app.watify.data.playlists.PlaylistsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MyPlaylistsUiState(
    /** Sesja == Guest — ekran pokazuje zachętę do logowania; brak wywołań. */
    val isGuest: Boolean = false,
    val items: List<PlaylistSummary> = emptyList(),
    val total: Int = 0,
    /** Pierwsze ładowanie / retry() / oczekiwanie na sesję (Loading). */
    val isLoading: Boolean = true,
    /** refresh() i onResume() (pull-to-refresh, powrót na ekran). */
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val endReached: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
)

/**
 * „Moje playlisty” — MP w docs/mobile-spec.md.
 *
 * Stronicowanie jak [app.watify.ui.recordings.RecordingsPager] (LS): następny offset =
 * offset ostatniej strony + liczba zwróconych elementów; koniec, gdy następny offset ≥ total albo
 * strona pusta; przy doklejaniu pomijane id już obecne. Każda zmiana użytkownika (sesji) zaczyna
 * nowe „pokolenie” — odpowiedzi wcześniejszych żądań są ignorowane (MP8, MP10).
 */
class MyPlaylistsViewModel(
    private val playlists: PlaylistsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val pageSize: Int = 20,
) : ViewModel() {
    private val _uiState = MutableStateFlow(MyPlaylistsUiState())
    val uiState: StateFlow<MyPlaylistsUiState> = _uiState.asStateFlow()

    /** Id zalogowanego, dla którego pokazujemy listę; null — gość albo sesja Loading. */
    private var userId: String? = null
    private var generation = 0
    private var nextOffset = 0
    private var firstPageJob: Job? = null
    private var loadMoreJob: Job? = null
    private var resumedOnce = false

    init {
        viewModelScope.launch {
            account.session.collect { session -> onSession(session) }
        }
    }

    fun refresh() {
        val s = _uiState.value
        if (userId == null || s.isLoading || s.isRefreshing) return // MP11, MP13
        loadFirstPage(refreshing = true)
    }

    fun retry() {
        val s = _uiState.value
        if (userId == null || s.isLoading || s.isRefreshing) return // MP11
        loadFirstPage(refreshing = false)
    }

    fun loadMore() {
        val user = userId ?: return // MP11
        val s = _uiState.value
        // LS8, LS7, LS13.
        if (s.isLoading || s.isRefreshing || s.isLoadingMore || s.endReached || s.items.isEmpty()) return
        _uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
        val offset = nextOffset
        val gen = generation
        loadMoreJob = viewModelScope.launch {
            val result = playlists.listForUser(user, pageSize, offset)
            if (gen != generation) return@launch
            when (result) {
                is ApiResult.Success -> {
                    val page = result.value
                    nextOffset = page.offset + page.items.size
                    _uiState.update { state ->
                        // LS12: pomijamy elementy już obecne na liście.
                        val known = state.items.mapTo(HashSet()) { it.id }
                        state.copy(
                            items = state.items + page.items.filter { known.add(it.id) },
                            total = page.total,
                            isLoadingMore = false,
                            endReached = isEnd(page),
                        )
                    }
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isLoadingMore = false, loadMoreError = translator.translate(result.failure))
                }
            }
        }
    }

    /** MP12: pierwsze wywołanie (wejście na ekran) — nic; kolejne (powrót) — jak refresh(). */
    fun onResume() {
        if (!resumedOnce) {
            resumedOnce = true
            return
        }
        val s = _uiState.value
        if (userId == null || s.isLoading || s.isRefreshing || s.isLoadingMore) return
        refresh()
    }

    private fun onSession(session: SessionState) {
        when (session) {
            SessionState.Loading -> {
                if (userId == null && !_uiState.value.isGuest) return // MP1: stan początkowy
                reset()
                userId = null
                _uiState.value = MyPlaylistsUiState()
            }
            SessionState.Guest -> {
                reset()
                userId = null
                _uiState.value = MyPlaylistsUiState(isGuest = true, isLoading = false) // MP3, MP8
            }
            is SessionState.LoggedIn -> {
                if (session.user.id == userId) return // ten sam użytkownik — lista zostaje
                reset()
                userId = session.user.id
                _uiState.value = MyPlaylistsUiState() // MP2, MP9, MP10: stan od nowa
                loadFirstPage(refreshing = false)
            }
        }
    }

    /** Porzuca trwające żądania; ich spóźnione odpowiedzi nic nie zmienią. */
    private fun reset() {
        generation++
        firstPageJob?.cancel()
        loadMoreJob?.cancel()
        firstPageJob = null
        loadMoreJob = null
        nextOffset = 0
    }

    /** Pierwsza strona: `refreshing` = odświeżenie (MP7), inaczej start / retry (MP2, MP5). */
    private fun loadFirstPage(refreshing: Boolean) {
        val user = userId ?: return
        // Odświeżenie zastępuje listę — doładowanie starej strony nie ma już sensu.
        loadMoreJob?.cancel()
        loadMoreJob = null
        firstPageJob?.cancel()
        _uiState.update {
            it.copy(
                isLoading = !refreshing,
                isRefreshing = refreshing,
                isLoadingMore = false,
                error = if (refreshing) it.error else null,
            )
        }
        val gen = generation
        firstPageJob = viewModelScope.launch {
            val result = playlists.listForUser(user, pageSize, 0)
            if (gen != generation) return@launch
            when (result) {
                is ApiResult.Success -> {
                    val page = result.value
                    nextOffset = page.offset + page.items.size
                    _uiState.update {
                        it.copy(
                            items = page.items.distinctBy { p -> p.id },
                            total = page.total,
                            isLoading = false,
                            isRefreshing = false,
                            endReached = isEnd(page),
                            error = null,
                            loadMoreError = null,
                        )
                    }
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isLoading = false, isRefreshing = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun isEnd(page: PlaylistPage): Boolean = page.items.isEmpty() || nextOffset >= page.total
}
