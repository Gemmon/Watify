package app.watify.ui.profile

import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.currentRecordingId
import app.watify.ui.common.SecondaryButton
import app.watify.ui.menu.BackAndMenuButtons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.users.UserProfile
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PlaylistListItem
import app.watify.ui.common.formatDate
import app.watify.ui.common.recordingsLabel
import app.watify.ui.recordings.FlashSnackbarEffect
import app.watify.ui.recordings.ListFooter
import app.watify.ui.recordings.LoadMoreEffect
import app.watify.ui.recordings.PlayableRecordingRow

/** Profil twórcy — opis w docs/mobile-spec.md, „Ekrany i sloty” (etap 5). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onOpenRecording: (String) -> Unit,
    onBack: () -> Unit,
    /** Komunikat jednorazowy (Snackbar), np. po usunięciu nagrania; po pokazaniu → [onFlashShown]. */
    flash: String?,
    onFlashShown: () -> Unit,
    /** Sekcja „Playlisty” (PP); pull-to-refresh odświeża też ją. */
    playlistsViewModel: ProfilePlaylistsViewModel? = null,
    onOpenPlaylist: (String) -> Unit = {},
    /** Pusta sekcja na własnym profilu — „Utwórz playlistę” (NewPlaylistRoute). */
    onCreatePlaylist: () -> Unit = {},
    /** Dolny pasek (miejsce na mini-odtwarzacz). */
    bottomBar: @Composable () -> Unit = {},
    /** Etap 7 (RT): dotknięcie wiersza gra, wyróżnienie bieżącego, „Dodaj do kolejki” w menu; null — bez odtwarzacza. */
    player: PlayerViewModel? = null,
    /** „Dodaj do playlisty” w menu wiersza (arkusz wyboru playlisty); null — gość, bez pozycji. */
    onAddToPlaylist: ((recordingId: String) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentId = currentRecordingId(player)
    val recordings = state.recordings
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val playlists = playlistsViewModel?.uiState?.collectAsStateWithLifecycle()?.value

    LoadMoreEffect(listState, recordings, onLoadMore = viewModel::loadMore)
    FlashSnackbarEffect(snackbar, flash, onFlashShown)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(state.profile?.displayName ?: "Profil", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = { BackAndMenuButtons(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = bottomBar,
    ) { padding ->
        val profile = state.profile
        val content = Modifier.fillMaxSize().padding(padding)
        when {
            state.notFound && profile == null -> NotFound(onBack, content)
            profile == null && state.error != null -> ErrorScreen(state.error!!, onRetry = viewModel::retry, modifier = content)
            profile == null -> LoadingBox(content)
            else -> PullToRefreshBox(
                isRefreshing = recordings.isRefreshing,
                onRefresh = {
                    viewModel.refresh()
                    playlistsViewModel?.refresh()
                },
                modifier = content,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    item(key = "header") { ProfileHeader(profile, state.isOwn) }
                    // Błąd odświeżenia profilu — profil zostaje na ekranie.
                    state.error?.let { error ->
                        item(key = "profileError") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) }
                    }
                    playlists?.let { section ->
                        playlistsSection(
                            section,
                            onOpenPlaylist = onOpenPlaylist,
                            onCreatePlaylist = onCreatePlaylist,
                            onRetry = { playlistsViewModel?.retry() },
                        )
                    }
                    when {
                        recordings.items.isEmpty() && recordings.isLoading -> item(key = "loading") {
                            LoadingBox(Modifier.fillParentMaxWidth().padding(vertical = 32.dp))
                        }
                        recordings.items.isEmpty() && recordings.error != null -> item(key = "recordingsError") {
                            ErrorScreen(recordings.error, onRetry = viewModel::refresh, modifier = Modifier.fillParentMaxWidth())
                        }
                        recordings.items.isEmpty() && recordings.endReached -> item(key = "empty") {
                            Box(Modifier.fillParentMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    "Brak nagrań.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        else -> {
                            recordings.error?.let { error ->
                                item(key = "error") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) }
                            }
                            // Autor każdego elementu to ten sam profil — bez osobnego celu dotyku.
                            // Bez „Profil twórcy” w menu — to ten sam profil.
                            itemsIndexed(recordings.items, key = { _, r -> r.id }) { index, _ ->
                                PlayableRecordingRow(
                                    recordings.items,
                                    index,
                                    player = player,
                                    currentId = currentId,
                                    onOpenRecording = onOpenRecording,
                                    onOpenProfile = null,
                                    onAddToPlaylist = onAddToPlaylist,
                                )
                            }
                            item(key = "footer") { ListFooter(recordings, onRetry = viewModel::loadMore) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sekcja „Playlisty” (PP) pod nagłówkiem profilu, nad nagraniami. Na cudzym profilu pusta sekcja
 * jest ukryta — także w trakcie ładowania, żeby nie mignęła i nie znikła.
 */
private fun LazyListScope.playlistsSection(
    state: ProfilePlaylistsUiState,
    onOpenPlaylist: (String) -> Unit,
    onCreatePlaylist: () -> Unit,
    onRetry: () -> Unit,
) {
    // LUKA: spec nie mówi, co cudzy profil pokazuje w trakcie ładowania — ukrywamy sekcję do odpowiedzi.
    val visible = state.isOwn || state.items.isNotEmpty() || state.error != null
    if (!visible) return
    item(key = "playlistsHeader") {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Playlisty", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            if (state.isOwn) {
                Text(
                    "Widzisz też swoje playlisty niepubliczne — inni widzą tu tylko publiczne.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    when {
        state.items.isEmpty() && state.isLoading -> item(key = "playlistsLoading") {
            Box(Modifier.fillParentMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        state.items.isEmpty() && state.error == null -> item(key = "playlistsEmpty") {
            // Tu tylko własny profil (cudzy pusty jest ukryty wyżej).
            Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Nie masz jeszcze playlist.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SecondaryButton(onClick = onCreatePlaylist) { Text("Utwórz playlistę") }
            }
        }
        else -> {
            items(state.items, key = { "playlist:" + it.id }) { playlist ->
                PlaylistListItem(playlist, onClick = { onOpenPlaylist(playlist.id) }, modifier = Modifier.padding(bottom = 8.dp))
            }
            if (state.truncated) {
                item(key = "playlistsTruncated") {
                    Text(
                        "Pokazano ${state.items.size} najnowszych playlist.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
        }
    }
    state.error?.let { error ->
        item(key = "playlistsError") {
            Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ErrorMessage(error)
                SecondaryButton(onClick = onRetry, enabled = !state.isLoading) { Text("Spróbuj ponownie") }
            }
        }
    }
    // LUKA: nagłówek „Nagrania” nie jest w spec — oddziela playlisty od listy nagrań (tylko gdy sekcja widoczna).
    item(key = "recordingsHeader") {
        Text(
            "Nagrania",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp).semantics { heading() },
        )
    }
}

@Composable
private fun ProfileHeader(profile: UserProfile, isOwn: Boolean) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            profile.displayName,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text("Dołączył(a) ${formatDate(profile.createdAtMillis)}", style = MaterialTheme.typography.bodyMedium, color = muted)
        val count = recordingsLabel(profile.recordingCount)
        Text(
            if (isOwn) "$count (tylko publiczne)" else count,
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
        )
        if (isOwn) {
            Text(
                "Widzisz też swoje nagrania niepubliczne — inni widzą tu tylko publiczne.",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
    }
}

@Composable
private fun NotFound(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Nie ma takiego użytkownika.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Sygnatura ekranu nie ma osobnej akcji „lista najnowszych” — profil otwiera się zawsze z innego ekranu.
        Button(onClick = onBack) { Text("Wszystkie nagrania") }
    }
}
