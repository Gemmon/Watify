package app.watify.ui.recordings

import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.currentRecordingId
import app.watify.ui.menu.MenuButton
import app.watify.ui.menu.WatifyLogo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox

/**
 * Lista najnowszych (ekran startowy): ☰ otwiera szufladę nawigacji (konto, ranking, playlisty, motyw),
 * lupa — wyszukiwarkę; przycisk „Wgraj”.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingsScreen(
    viewModel: RecordingsViewModel,
    onOpenRecording: (String) -> Unit,
    onUpload: () -> Unit,
    /** Lupa „Szukaj” (SearchRoute). */
    onOpenSearch: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    flash: String? = null,
    onFlashShown: () -> Unit = {},
    /** Dolny pasek (miejsce na mini-odtwarzacz). */
    bottomBar: @Composable () -> Unit = {},
    /** Etap 7 (RT): dotknięcie wiersza gra, wyróżnienie bieżącego, „Dodaj do kolejki” w menu; null — bez odtwarzacza. */
    player: PlayerViewModel? = null,
    /** „Dodaj do playlisty” w menu wiersza (arkusz wyboru playlisty); null — gość, bez pozycji. */
    onAddToPlaylist: ((recordingId: String) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentId = currentRecordingId(player)
    val listState = rememberLazyListState()

    val snackbar = remember { SnackbarHostState() }

    LoadMoreEffect(listState, state, onLoadMore = viewModel::loadMore)
    FlashSnackbarEffect(snackbar, flash, onFlashShown)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { WatifyLogo() },
                navigationIcon = { MenuButton() },
                actions = {
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Filled.Search, contentDescription = "Szukaj")
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onUpload,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Wgraj") },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // Miejsce pod FAB, żeby nie zasłaniał ostatniego elementu.
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            ) {
                when {
                    state.items.isEmpty() && state.isLoading -> item { LoadingBox(Modifier.fillParentMaxSize()) }
                    state.items.isEmpty() && state.error != null -> item {
                        ErrorScreen(state.error!!, onRetry = viewModel::retry, modifier = Modifier.fillParentMaxSize())
                    }
                    state.items.isEmpty() && state.endReached -> item {
                        EmptyState(onUpload, Modifier.fillParentMaxSize())
                    }
                    else -> {
                        // Błąd odświeżania przy niepustej liście — lista zostaje, komunikat nad nią.
                        state.error?.let { error ->
                            item(key = "error") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) }
                        }
                        itemsIndexed(state.items, key = { _, r -> r.id }) { index, _ ->
                            PlayableRecordingRow(
                                state.items,
                                index,
                                player = player,
                                currentId = currentId,
                                onOpenRecording = onOpenRecording,
                                onOpenProfile = onOpenProfile,
                                onAddToPlaylist = onAddToPlaylist,
                            )
                        }
                        item(key = "footer") { ListFooter(state, onRetry = viewModel::loadMore) }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(onUpload: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Nie ma jeszcze żadnych nagrań.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onUpload) { Text("Dodaj pierwsze nagranie") }
    }
}
