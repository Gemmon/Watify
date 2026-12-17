package app.watify.ui.home

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.error.TextResource
import app.watify.core.map
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.home.HomeRepository
import app.watify.data.home.ShelfKind
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackSort
import app.watify.data.tracks.TracksRepository
import app.watify.player.queue.ListenSource
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShelfUi(
    val title: TextResource,
    val source: String,
    val emptyText: TextResource? = null,
    /** null while it loads. */
    val tracks: List<Track>? = null,
    val error: String? = null,
)

data class OnboardingUi(
    val genres: List<String> = emptyList(),
    val picked: Set<String> = emptySet(),
    val isSaving: Boolean = false,
    val error: String? = null,
) {
    val canSave: Boolean get() = !isSaving && picked.size >= HomeRepository.MIN_GENRES
}

data class HomeUiState(
    /** null until the session is known. */
    val isGuest: Boolean? = null,
    /** New tracks, for guests. */
    val newTracks: PagedState<Track> = PagedState(),
    val shelves: List<ShelfUi> = emptyList(),
    /** null when the user has picked genres already. */
    val onboarding: OnboardingUi? = null,
    val isRefreshing: Boolean = false,
)

/** The start screen: shelves for a signed-in user, the newest tracks for a guest. */
class HomeViewModel(
    private val home: HomeRepository,
    private val tracks: TracksRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val pager = Pager(
        viewModelScope, translator, key = Track::id,
        onChange = { list -> _uiState.update { it.copy(newTracks = list) } },
    ) { cursor -> tracks.list(TrackSort.New, cursor = cursor) }

    private var shelvesJob: Job? = null
    private var viewer: String? = null

    init {
        viewModelScope.launch { account.session.collect(::onSession) }
    }

    fun refresh() {
        when (_uiState.value.isGuest) {
            null -> Unit
            true -> pager.refresh()
            false -> {
                if (_uiState.value.isRefreshing) return
                _uiState.update { it.copy(isRefreshing = true) }
                loadShelves()
            }
        }
    }

    fun retry() = pager.retry()
    fun loadMore() = pager.loadMore()

    private fun onSession(session: SessionState) {
        if (session is SessionState.Loading) return
        val id = (session as? SessionState.LoggedIn)?.user?.id
        if (_uiState.value.isGuest != null && id == viewer) return
        viewer = id
        shelvesJob?.cancel()
        pager.reset()
        _uiState.value = HomeUiState(isGuest = id == null, shelves = if (id == null) emptyList() else emptyShelves())
        if (id == null) pager.start() else loadShelves()
    }

    /** Every shelf on its own: a slow or failed one does not hold up the others. */
    private fun loadShelves() {
        shelvesJob?.cancel()
        shelvesJob = viewModelScope.launch {
            coroutineScope {
                ShelfKind.entries.forEach { kind ->
                    launch {
                        val result = home.shelf(kind)
                        setShelf(kind.source, result.map { it.tracks }) { shelf ->
                            val because = (result as? ApiResult.Success)?.value?.because
                            if (because == null) shelf else shelf.copy(title = TextResource(R.string.home_because_you_listened_to_because, because))
                        }
                    }
                }
                launch { setShelf(ListenSource.FEED, home.feed().map { it.items }) }
                launch { loadOnboarding() }
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    private fun setShelf(source: String, result: ApiResult<List<Track>>, change: (ShelfUi) -> ShelfUi = { it }) =
        _uiState.update { state ->
            state.copy(
                shelves = state.shelves.map { shelf ->
                    if (shelf.source != source) return@map shelf
                    change(
                        when (result) {
                            is ApiResult.Success -> shelf.copy(tracks = result.value, error = null)
                            is ApiResult.Failure -> shelf.copy(error = translator.translate(result.failure))
                        },
                    )
                },
            )
        }

    private suspend fun loadOnboarding() {
        val picked = (home.onboardingGenres() as? ApiResult.Success)?.value ?: return
        if (picked.size >= HomeRepository.MIN_GENRES) {
            _uiState.update { it.copy(onboarding = null) }
            return
        }
        val genres = (tracks.genres() as? ApiResult.Success)?.value ?: return
        _uiState.update { state ->
            val open = state.onboarding ?: OnboardingUi(picked = picked.toSet())
            state.copy(onboarding = open.copy(genres = genres.map { it.name }))
        }
    }

    fun toggleGenre(genre: String) = editOnboarding {
        it.copy(picked = if (genre in it.picked) it.picked - genre else it.picked + genre, error = null)
    }

    fun saveGenres() {
        val onboarding = _uiState.value.onboarding ?: return
        if (!onboarding.canSave) return
        editOnboarding { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            when (val result = home.setOnboardingGenres(onboarding.picked.sorted())) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(onboarding = null) }
                    loadShelves()
                }
                is ApiResult.Failure -> editOnboarding {
                    it.copy(isSaving = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun editOnboarding(change: (OnboardingUi) -> OnboardingUi) =
        _uiState.update { it.copy(onboarding = it.onboarding?.let(change)) }

    /** In the order of the web app. An empty TextResource(R.string.home_because_you_listened) stays hidden. */
    private fun emptyShelves() = listOf(
        ShelfUi(
            TextResource(R.string.home_for_you), ShelfKind.ForYou.source,
            TextResource(R.string.home_nothing_to_recommend_yet_pick_some_genres),
        ),
        ShelfUi(TextResource(R.string.home_because_you_listened), ShelfKind.BecauseYouListened.source),
        ShelfUi(
            TextResource(R.string.home_new_from_people_you_follow), ListenSource.FEED,
            TextResource(R.string.home_followed_creators_empty),
        ),
        ShelfUi(TextResource(R.string.home_popular_in_your_genres), ShelfKind.PopularInGenres.source, TextResource(R.string.home_nothing_here_yet)),
    )
}
