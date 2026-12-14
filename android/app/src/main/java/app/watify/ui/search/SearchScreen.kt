package app.watify.ui.search

import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.currentRecordingId
import app.watify.ui.menu.BackAndMenuButtons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.recordings.ListFooter
import app.watify.ui.recordings.LoadMoreEffect
import app.watify.ui.recordings.PlayableRecordingRow

/** Wyszukiwarka — opis w docs/mobile-spec.md, „Ekrany i sloty” (etap 5). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onOpenRecording: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onBack: () -> Unit,
    /** Dolny pasek (miejsce na mini-odtwarzacz). */
    bottomBar: @Composable () -> Unit = {},
    /** Etap 7 (RT): dotknięcie wiersza gra, wyróżnienie bieżącego, „Dodaj do kolejki” w menu; null — bez odtwarzacza. */
    player: PlayerViewModel? = null,
    /** „Dodaj do playlisty” w menu wiersza (arkusz wyboru playlisty); null — gość, bez pozycji. */
    onAddToPlaylist: ((recordingId: String) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentId = currentRecordingId(player)
    val results = state.results
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LoadMoreEffect(listState, results, onLoadMore = viewModel::loadMore)
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val submit: () -> Unit = {
        viewModel.submit()
        keyboard?.hide()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { BackAndMenuButtons(onBack) },
                title = {
                    TextField(
                        value = state.query,
                        onValueChange = viewModel::onQueryChange,
                        placeholder = { Text("Szukaj nagrań lub twórców") },
                        singleLine = true,
                        isError = state.queryError != null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        // Web: pole wyszukiwania rounded-full na tle ink-100 / white/5, bez linii pod spodem.
                        shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            errorContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            errorIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    )
                },
                actions = {
                    IconButton(onClick = submit) {
                        Icon(Icons.Filled.Search, contentDescription = "Szukaj")
                    }
                },
            )
        },
        bottomBar = bottomBar,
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
                state.queryError?.let { error ->
                    item(key = "queryError") {
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
                val query = state.submittedQuery
                if (query == null) {
                    item(key = "hint") {
                        Text(
                            "Wpisz tytuł nagrania albo nazwę twórcy.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    return@LazyColumn
                }
                item(key = "header") {
                    Text(
                        "Wyniki dla „$query”",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp).semantics { heading() },
                    )
                }
                when {
                    results.items.isEmpty() && results.isLoading -> item(key = "loading") {
                        LoadingBox(Modifier.fillParentMaxWidth().padding(vertical = 32.dp))
                    }
                    results.items.isEmpty() && results.error != null -> item(key = "fullError") {
                        ErrorScreen(results.error, onRetry = viewModel::retry, modifier = Modifier.fillParentMaxWidth())
                    }
                    results.items.isEmpty() && results.endReached -> item(key = "empty") {
                        Box(Modifier.fillParentMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "Nic nie znaleziono.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        // Błąd odświeżania przy niepustej liście — lista zostaje, komunikat nad nią.
                        results.error?.let { error ->
                            item(key = "error") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) }
                        }
                        itemsIndexed(results.items, key = { _, r -> r.id }) { index, _ ->
                            PlayableRecordingRow(
                                results.items,
                                index,
                                player = player,
                                currentId = currentId,
                                onOpenRecording = onOpenRecording,
                                onOpenProfile = onOpenProfile,
                                onAddToPlaylist = onAddToPlaylist,
                            )
                        }
                        item(key = "footer") { ListFooter(results, onRetry = viewModel::loadMore) }
                    }
                }
            }
        }
    }
}
