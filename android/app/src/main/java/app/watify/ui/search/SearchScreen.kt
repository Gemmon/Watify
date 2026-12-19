package app.watify.ui.search

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.tracks.FoundUser
import app.watify.data.tracks.SearchSort
import app.watify.player.queue.ListenSource
import app.watify.ui.common.ActionButton
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ChoiceField
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.LinkButton
import app.watify.ui.common.listPadding
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatCard
import app.watify.ui.common.describe
import app.watify.ui.common.WatIcons
import app.watify.ui.menu.MenuButton
import app.watify.ui.player.currentTrack
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.trackItems
import app.watify.ui.tracks.withoutBlocked
import kotlinx.coroutines.flow.filter
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchScreen(viewModel: SearchViewModel, actions: RowActions) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val results = withoutBlocked(state.results)
    val blocked = LocalBlockedUsers.current
    val current = currentTrack(actions.player)
    val listState = rememberLazyListState()
    val emptyTracksText = stringResource(R.string.search_no_tracks_match)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var showFilters by rememberSaveable { mutableStateOf(false) }

    LoadMoreEffect(listState, results, onLoadMore = viewModel::loadMore)
    // Only for a new search: coming back from a result must not open the keyboard.
    LaunchedEffect(Unit) { if (state.submitted == null) focusRequester.requestFocus() }

    val submit: () -> Unit = {
        viewModel.submit()
        showFilters = false
        keyboard?.hide()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { MenuButton() },
                title = {
                    TextField(
                        value = state.form.query,
                        onValueChange = { text -> viewModel.onFormChange { it.copy(query = text) } },
                        placeholder = { Text(stringResource(R.string.search_tracks_or_people)) },
                        singleLine = true,
                        isError = state.queryError != null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            errorContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            errorIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .describe(stringResource(R.string.search_search_words)),
                    )
                },
                actions = {
                    IconButton(onClick = submit) { Icon(WatIcons.Search, contentDescription = stringResource(R.string.search_title)) }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = results.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = listPadding(padding),
            ) {
                item(key = "filters") {
                    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.queryError?.let { ErrorMessage(it) }
                        SecondaryButton(onClick = { showFilters = !showFilters }) {
                            Text(stringResource(if (showFilters) R.string.search_hide_filters else R.string.search_filters))
                        }
                        ActiveFilters(state.form, onRemove = viewModel::removeFilter, onClear = viewModel::clearFilters)
                        if (showFilters) {
                            Filters(state, viewModel, { actions.player?.state?.value?.isActive == true }, submit)
                        }
                    }
                }
                if (state.submitted == null) {
                    item(key = "hint") {
                        CenteredMessage(stringResource(R.string.search_type_a_title_a_tag), Modifier.fillParentMaxWidth(), icon = WatIcons.Search)
                    }
                    return@LazyColumn
                }
                val users = state.users.filter { it.id !in blocked }
                if (users.isNotEmpty()) {
                    item(key = "people") { People(users, actions.onOpenProfile) }
                }
                item(key = "tracks") { Heading(stringResource(R.string.common_tracks)) }
                trackItems(
                    results, current, actions,
                    emptyText = emptyTracksText,
                    listenSource = ListenSource.SEARCH,
                    onRetry = viewModel::retry,
                    onLoadMore = viewModel::loadMore,
                )
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun People(users: List<FoundUser>, onOpenProfile: (String) -> Unit) {
    Column {
        Heading(stringResource(R.string.search_people))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            users.forEach { user ->
                SuggestionChip(onClick = { onOpenProfile(user.id) }, label = { Text(user.displayName) })
            }
        }
    }
}

/** A chip for every filter that is set, which takes it away, and one button for all of them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveFilters(form: SearchForm, onRemove: (SearchFilter) -> Unit, onClear: () -> Unit) {
    val active = form.activeFilters
    if (active.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        active.forEach { filter ->
            val label = filterLabel(form, filter)
            InputChip(
                selected = false,
                onClick = { onRemove(filter) },
                label = { Text(label) },
                trailingIcon = {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize))
                },
                modifier = Modifier.describe(stringResource(R.string.search_remove_filter, label)),
            )
        }
        LinkButton(onClick = onClear) { Text(stringResource(R.string.search_clear_all)) }
    }
}

@Composable
private fun filterLabel(form: SearchForm, filter: SearchFilter): String = when (filter) {
    SearchFilter.Genre -> form.genre.orEmpty()
    SearchFilter.Tempo -> tempoLabel(form.chosenTempo)
    SearchFilter.Key -> listOfNotNull(form.note, form.scale?.let { scaleLabels()[it] }).joinToString(" ")
}

/** The API's names of the scales with the ones shown. */
@Composable
private fun scaleLabels() = mapOf(
    MAJOR to stringResource(R.string.search_major),
    MINOR to stringResource(R.string.search_minor),
)

@Composable
private fun Filters(
    state: SearchUiState,
    viewModel: SearchViewModel,
    musicPlaying: () -> Boolean,
    onSubmit: () -> Unit,
) {
    val form = state.form
    val sortLabels = sortLabels()
    val scaleLabels = scaleLabels()
    WatCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ChoiceField(
                stringResource(R.string.browse_genre), form.genre, state.genres,
                onChange = { genre -> viewModel.onFormChange { it.copy(genre = genre) } },
                emptyLabel = stringResource(R.string.search_any_genre),
            )
            TempoFilter(state, viewModel, musicPlaying)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoiceField(
                    stringResource(R.string.search_key), form.note, NOTES,
                    onChange = { note ->
                        viewModel.onFormChange { it.copy(note = note, scale = it.scale.takeIf { note != null }) }
                    },
                    modifier = Modifier.weight(1f),
                    emptyLabel = stringResource(R.string.search_any_key),
                )
                ChoiceField(
                    stringResource(R.string.search_scale), form.scale?.let { scaleLabels[it] }, scaleLabels.values.toList(),
                    onChange = { label ->
                        val scale = scaleLabels.entries.firstOrNull { it.value == label }?.key
                        viewModel.onFormChange { it.copy(scale = scale) }
                    },
                    enabled = form.note != null,
                    modifier = Modifier.weight(1f),
                    emptyLabel = stringResource(R.string.search_either),
                )
            }
            ChoiceField(
                stringResource(R.string.search_sort_by), sortLabels.getValue(form.sort).takeIf { form.sort != SearchSort.Relevance },
                sortLabels.filterKeys { it != SearchSort.Relevance }.values.toList(),
                onChange = { label ->
                    val sort = sortLabels.entries.firstOrNull { it.value == label }?.key ?: SearchSort.Relevance
                    viewModel.onFormChange { it.copy(sort = sort) }
                },
                emptyLabel = sortLabels.getValue(SearchSort.Relevance),
            )
            ActionButton(onClick = onSubmit) { Text(stringResource(R.string.search_title)) }
        }
    }
}

@Composable
private fun sortLabels() = mapOf(
    SearchSort.Relevance to stringResource(R.string.search_best_match),
    SearchSort.New to stringResource(R.string.browse_newest),
    SearchSort.Popular to stringResource(R.string.browse_most_played),
)

/**
 * One slider that looks around a tempo, and "Any BPM" for no tempo filter (D-067).
 * Moving the slider turns "Any BPM" off; turning that off by hand takes the tempo it rests on.
 * While the slider moves, it ticks quietly in the chosen tempo.
 */
@Composable
private fun TempoFilter(state: SearchUiState, viewModel: SearchViewModel, musicPlaying: () -> Boolean) {
    val form = state.form
    val ticker = rememberTempoTicker(musicPlaying)
    val interaction = remember { MutableInteractionSource() }
    val dragged by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    LaunchedEffect(state.tick) { if (!state.tick) ticker.stop() }

    Column {
        Text(stringResource(R.string.search_tempo_label, tempoLabel(form.chosenTempo)), style = MaterialTheme.typography.labelLarge)
        // The line is there also without a tempo, so the slider does not jump under the finger
        // when its first move turns "Any BPM" off.
        Text(
            form.chosenTempo?.let { rangeLabel(it) } ?: stringResource(R.string.search_all_tempos),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = form.tempo.toFloat(),
                onValueChange = { value ->
                    val tempo = value.roundToInt()
                    if (tempo != form.tempo || form.anyBpm) viewModel.onFormChange { it.withTempo(tempo) }
                    if (state.tick) ticker.tickAt(tempo.coerceIn(BPM_DOMAIN), held = dragged || pressed)
                },
                onValueChangeFinished = ticker::letGo,
                valueRange = BPM_DOMAIN.first.toFloat()..BPM_DOMAIN.last.toFloat(),
                interactionSource = interaction,
                modifier = Modifier.weight(1f).describe(stringResource(R.string.browse_tempo)),
            )
            IconButton(onClick = { viewModel.setTick(!state.tick) }) {
                Icon(
                    painterResource(if (state.tick) R.drawable.ic_volume else R.drawable.ic_muted),
                    contentDescription = if (state.tick) stringResource(R.string.search_turn_tempo_ticking_off) else stringResource(R.string.search_turn_tempo_ticking_on),
                )
            }
        }
        CheckRow(stringResource(R.string.search_any_bpm), form.anyBpm) { any -> viewModel.onFormChange { it.copy(anyBpm = any) } }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label)
    }
}

@Composable
private fun tempoLabel(tempo: Int?): String =
    if (tempo == null) stringResource(R.string.search_any_bpm)
    else stringResource(R.string.search_tempo_value, tempo, BPM_SPREAD)

@Composable
private fun rangeLabel(tempo: Int): String =
    stringResource(R.string.search_tempo_range, tempo - BPM_SPREAD, tempo + BPM_SPREAD)
