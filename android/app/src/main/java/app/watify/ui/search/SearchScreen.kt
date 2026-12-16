package app.watify.ui.search

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Scaffold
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
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ChoiceField
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatCard
import app.watify.ui.menu.BackAndMenuButtons
import app.watify.ui.player.currentTrackId
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.trackItems
import app.watify.ui.tracks.withoutBlocked
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchScreen(viewModel: SearchViewModel, actions: RowActions, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val results = withoutBlocked(state.results)
    val blocked = LocalBlockedUsers.current
    val currentId = currentTrackId(actions.player)
    val listState = rememberLazyListState()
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
                navigationIcon = { BackAndMenuButtons(onBack) },
                title = {
                    TextField(
                        value = state.form.query,
                        onValueChange = { text -> viewModel.onFormChange { it.copy(query = text) } },
                        placeholder = { Text("Tracks or people") },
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
                            .semantics { contentDescription = "Search words" },
                    )
                },
                actions = {
                    IconButton(onClick = submit) { Icon(Icons.Filled.Search, contentDescription = "Search") }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = results.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                item(key = "filters") {
                    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.queryError?.let { ErrorMessage(it) }
                        val count = state.form.filterCount
                        SecondaryButton(onClick = { showFilters = !showFilters }) {
                            Text((if (showFilters) "Hide filters" else "Filters") + if (count > 0) " ($count)" else "")
                        }
                        if (showFilters) {
                            Filters(state, viewModel, { actions.player?.state?.value?.isActive == true }, submit)
                        }
                    }
                }
                if (state.submitted == null) {
                    item(key = "hint") {
                        CenteredMessage("Type a title, a tag or a name, or pick filters.", Modifier.fillParentMaxWidth())
                    }
                    return@LazyColumn
                }
                val users = state.users.filter { it.id !in blocked }
                if (users.isNotEmpty()) {
                    item(key = "people") { People(users, actions.onOpenProfile) }
                }
                item(key = "tracks") { Heading("Tracks") }
                trackItems(
                    results, currentId, actions,
                    emptyText = "No tracks match.",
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
        Heading("People")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            users.forEach { user ->
                SuggestionChip(onClick = { onOpenProfile(user.id) }, label = { Text(user.displayName) })
            }
        }
    }
}

@Composable
private fun Filters(
    state: SearchUiState,
    viewModel: SearchViewModel,
    musicPlaying: () -> Boolean,
    onSubmit: () -> Unit,
) {
    val form = state.form
    WatCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ChoiceField(
                "Genre", form.genre, state.genres,
                onChange = { genre -> viewModel.onFormChange { it.copy(genre = genre) } },
                emptyLabel = "Any genre",
            )
            TempoFilter(state, viewModel, musicPlaying)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoiceField(
                    "Key", form.note, NOTES,
                    onChange = { note ->
                        viewModel.onFormChange { it.copy(note = note, scale = it.scale.takeIf { note != null }) }
                    },
                    modifier = Modifier.weight(1f),
                    emptyLabel = "Any key",
                )
                ChoiceField(
                    "Scale", form.scale, listOf("major", "minor"),
                    onChange = { scale -> viewModel.onFormChange { it.copy(scale = scale) } },
                    enabled = form.note != null,
                    modifier = Modifier.weight(1f),
                    emptyLabel = "Either",
                )
            }
            ChoiceField(
                "Sort by", SORT_LABELS.getValue(form.sort).takeIf { form.sort != SearchSort.Relevance },
                SORT_LABELS.filterKeys { it != SearchSort.Relevance }.values.toList(),
                onChange = { label ->
                    val sort = SORT_LABELS.entries.firstOrNull { it.value == label }?.key ?: SearchSort.Relevance
                    viewModel.onFormChange { it.copy(sort = sort) }
                },
                emptyLabel = SORT_LABELS.getValue(SearchSort.Relevance),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSubmit) { Text("Search") }
                LinkButton(onClick = viewModel::clearFilters) { Text("Clear filters") }
            }
        }
    }
}

private val SORT_LABELS = mapOf(
    SearchSort.Relevance to "Best match",
    SearchSort.New to "Newest",
    SearchSort.Popular to "Most played",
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
        Text("Tempo: ${tempoLabel(form.chosenTempo)}", style = MaterialTheme.typography.labelLarge)
        // The line is there also without a tempo, so the slider does not jump under the finger
        // when its first move turns "Any BPM" off.
        Text(
            form.chosenTempo?.let(::rangeLabel) ?: "All tempos",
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
                modifier = Modifier.weight(1f).semantics { contentDescription = "Tempo" },
            )
            IconButton(onClick = { viewModel.setTick(!state.tick) }) {
                Icon(
                    painterResource(if (state.tick) R.drawable.ic_volume else R.drawable.ic_muted),
                    contentDescription = if (state.tick) "Turn tempo ticking off" else "Turn tempo ticking on",
                )
            }
        }
        CheckRow("Any BPM", form.anyBpm) { any -> viewModel.onFormChange { it.copy(anyBpm = any) } }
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
