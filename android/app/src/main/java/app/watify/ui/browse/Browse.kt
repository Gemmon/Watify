package app.watify.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.tracks.BpmRange
import app.watify.data.tracks.GenreInfo
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackFilters
import app.watify.data.tracks.TrackSort
import app.watify.data.tracks.TracksRepository
import app.watify.player.queue.ListenSource
import app.watify.ui.common.ChoiceChip
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import app.watify.ui.menu.MenuButton
import app.watify.ui.player.currentTrack
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.trackItems
import app.watify.ui.tracks.withoutBlocked
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.max

data class BrowseUiState(
    val genres: List<GenreInfo> = emptyList(),
    val ranges: List<BpmRange> = emptyList(),
    val filters: TrackFilters = TrackFilters(),
    val sort: TrackSort = TrackSort.New,
    val tracks: PagedState<Track> = PagedState(isLoading = true),
) {
    val styles: List<String> get() = genres.firstOrNull { it.name == filters.genre }?.styles.orEmpty()
}

/** All published tracks, narrowed by genre, style and tempo. */
class BrowseViewModel(
    private val tracks: TracksRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(BrowseUiState())
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    private val pager = Pager(
        viewModelScope, translator, key = Track::id,
        onChange = { list -> _uiState.update { it.copy(tracks = list) } },
    ) { cursor ->
        val s = _uiState.value
        tracks.list(s.sort, s.filters, cursor = cursor)
    }

    private var rangesJob: Job? = null

    init {
        loadGenres()
        loadRanges()
        pager.start()
    }

    /** Another genre drops the style, as it belongs to its genre; the tempo stays. */
    fun selectGenre(genre: String?) = select { it.copy(genre = genre, style = null) }
    fun selectStyle(style: String?) = select { it.copy(style = style) }
    fun selectRange(range: BpmRange?) = select { it.copy(bpmMin = range?.min, bpmMax = range?.max) }

    fun selectSort(sort: TrackSort) {
        if (sort == _uiState.value.sort) return
        _uiState.update { it.copy(sort = sort) }
        restart()
    }

    fun refresh() {
        loadGenres()
        loadRanges()
        pager.refresh()
    }

    fun retry() {
        loadGenres()
        loadRanges()
        pager.retry()
    }

    fun loadMore() = pager.loadMore()

    private fun select(change: (TrackFilters) -> TrackFilters) {
        val before = _uiState.value.filters
        val filters = change(before)
        if (filters == before) return
        _uiState.update { it.copy(filters = filters) }
        if (filters.genre != before.genre) loadRanges()
        restart()
    }

    private fun restart() {
        pager.reset()
        pager.start()
    }

    /** Without them only the chips are missing, so a failure stays silent; a refresh asks again. */
    private fun loadGenres() {
        viewModelScope.launch {
            (tracks.genres() as? ApiResult.Success)?.let { r -> _uiState.update { it.copy(genres = r.value) } }
        }
    }

    private fun loadRanges() {
        rangesJob?.cancel()
        rangesJob = viewModelScope.launch {
            (tracks.bpmRanges(_uiState.value.filters.genre) as? ApiResult.Success)
                ?.let { r -> _uiState.update { it.copy(ranges = r.value) } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowseScreen(viewModel: BrowseViewModel, actions: RowActions) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val list = withoutBlocked(state.tracks)
    val current = currentTrack(actions.player)
    val listState = rememberLazyListState()
    val emptyTracksText = stringResource(R.string.browse_no_tracks_here_yet)
    LoadMoreEffect(listState, list, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.browse_title)) }, navigationIcon = { MenuButton() }) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = list.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = listPadding(padding, horizontal = 0.dp)) {
                item(key = "filters") {
                    Column(Modifier.padding(bottom = 8.dp)) {
                        val filters = state.filters
                        ChipRow(stringResource(R.string.browse_genre), stringResource(R.string.browse_all_genres), filters.genre == null, { viewModel.selectGenre(null) }) {
                            items(state.genres, key = { it.name }) { genre ->
                                ChoiceChip(
                                    stringResource(R.string.browse_label_with_count, genre.name, genre.trackCount),
                                    selected = genre.name == filters.genre,
                                    onClick = { viewModel.selectGenre(genre.name) },
                                )
                            }
                        }
                        if (state.styles.isNotEmpty()) {
                            ChipRow(stringResource(R.string.browse_style), stringResource(R.string.browse_all_styles), filters.style == null, { viewModel.selectStyle(null) }) {
                                items(state.styles, key = { it }) { style ->
                                    ChoiceChip(
                                        style,
                                        selected = style == filters.style,
                                        onClick = { viewModel.selectStyle(style) },
                                    )
                                }
                            }
                        }
                        val anyTempo = filters.bpmMin == null && filters.bpmMax == null
                        ChipRow(stringResource(R.string.browse_tempo), stringResource(R.string.browse_any_tempo), anyTempo, { viewModel.selectRange(null) }) {
                            items(state.ranges, key = { it.label }) { range ->
                                ChoiceChip(
                                    stringResource(R.string.browse_label_with_count, range.label, range.trackCount),
                                    selected = !anyTempo && range.min == filters.bpmMin && range.max == filters.bpmMax,
                                    onClick = { viewModel.selectRange(range) },
                                )
                            }
                        }
                        ChipRow(stringResource(R.string.browse_order), stringResource(R.string.browse_newest), state.sort == TrackSort.New, { viewModel.selectSort(TrackSort.New) }) {
                            item {
                                ChoiceChip(
                                    stringResource(R.string.browse_most_played),
                                    selected = state.sort == TrackSort.Popular,
                                    onClick = { viewModel.selectSort(TrackSort.Popular) },
                                )
                            }
                        }
                    }
                }
                trackItems(
                    list, current, actions,
                    emptyText = emptyTracksText,
                    listenSource = ListenSource.SEARCH,
                    onRetry = viewModel::retry,
                    onLoadMore = viewModel::loadMore,
                    horizontalPadding = 16.dp,
                )
            }
        }
    }
}

/** One scrolling row of choices, the first of which is "no limit". */
@Composable
private fun ChipRow(
    title: String,
    anyLabel: String,
    isAny: Boolean,
    onAny: () -> Unit,
    chips: LazyListScope.() -> Unit,
) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
    )
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ChoiceChip(anyLabel, selected = isAny, onClick = onAny) }
        chips()
    }
}
