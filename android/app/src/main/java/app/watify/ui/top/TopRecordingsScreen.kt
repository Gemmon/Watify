package app.watify.ui.top

import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.currentRecordingId
import app.watify.ui.common.SecondaryButton
import app.watify.ui.menu.BackAndMenuButtons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.recordings.ListFooter
import app.watify.ui.recordings.LoadMoreEffect
import app.watify.ui.recordings.PlayableRecordingRow

/** „Najwyżej oceniane”: lista z pozycją, średnią i liczbą ocen; stronicowanie jak lista najnowszych. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopRecordingsScreen(
    viewModel: TopRecordingsViewModel,
    onOpenRecording: (String) -> Unit,
    onBack: () -> Unit,
    /** Nazwa autora w elemencie listy → profil. */
    onOpenProfile: (String) -> Unit = {},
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

    LoadMoreEffect(listState, state, onLoadMore = viewModel::loadMore)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Najwyżej oceniane") },
                navigationIcon = { BackAndMenuButtons(onBack) },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                when {
                    state.items.isEmpty() && state.isLoading -> item { LoadingBox(Modifier.fillParentMaxSize()) }
                    state.items.isEmpty() && state.error != null -> item {
                        ErrorScreen(state.error!!, onRetry = viewModel::retry, modifier = Modifier.fillParentMaxSize())
                    }
                    state.items.isEmpty() && state.endReached -> item {
                        EmptyState(onBack, Modifier.fillParentMaxSize())
                    }
                    else -> {
                        item(key = "hint") {
                            Text(
                                "Kolejność uwzględnia średnią i liczbę ocen — jedna wysoka ocena nie wystarczy na szczyt.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                        }
                        // Błąd odświeżania przy niepustej liście — lista zostaje, komunikat nad nią.
                        state.error?.let { error ->
                            item(key = "error") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) }
                        }
                        // Pozycja = kolejność na liście (strony doklejane po kolei, bez duplikatów).
                        itemsIndexed(state.items, key = { _, r -> r.id }) { index, _ ->
                            PlayableRecordingRow(
                                state.items,
                                index,
                                player = player,
                                currentId = currentId,
                                onOpenRecording = onOpenRecording,
                                onOpenProfile = onOpenProfile,
                                onAddToPlaylist = onAddToPlaylist,
                                position = index + 1,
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
private fun EmptyState(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Nic jeszcze nie oceniono.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SecondaryButton(onClick = onBack) { Text("Przejrzyj najnowsze nagrania") }
    }
}
