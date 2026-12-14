package app.watify.ui.playlists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.recordings.Visibility
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PLAYLIST_DESCRIPTION_MAX
import app.watify.ui.common.PLAYLIST_NAME_MAX
import app.watify.ui.common.PLAYLIST_UNLISTED_HINT
import app.watify.ui.common.PlaylistListItem
import app.watify.ui.common.VisibilityChooser
import app.watify.ui.common.playlistVisibilityLabel
import app.watify.ui.menu.BackAndMenuButtons
import app.watify.ui.menu.BackButton
import app.watify.ui.recordings.FlashSnackbarEffect
import app.watify.ui.recordings.ListFooter
import app.watify.ui.recordings.LoadMoreEffect
import app.watify.ui.recordings.RecordingsUiState

/** „Moje playlisty”. [flash] → Snackbar, potem [onFlashShown]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyPlaylistsScreen(
    viewModel: MyPlaylistsViewModel,
    onOpenPlaylist: (String) -> Unit,
    onNewPlaylist: () -> Unit,
    onLogin: () -> Unit,
    onBack: () -> Unit,
    flash: String?,
    onFlashShown: () -> Unit,
    /** Dolny pasek (miejsce na mini-odtwarzacz). */
    bottomBar: @Composable () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }

    // MP12: powrót na ekran (np. po utworzeniu lub zmianie playlisty) odświeża listę.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    // Wspólne części listy nagrań patrzą tylko na stan doładowania.
    val pagingState = RecordingsUiState(isLoadingMore = state.isLoadingMore, loadMoreError = state.loadMoreError)
    LoadMoreEffect(listState, pagingState, onLoadMore = viewModel::loadMore)
    FlashSnackbarEffect(snackbar, flash, onFlashShown)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Moje playlisty") },
                navigationIcon = { BackAndMenuButtons(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = bottomBar,
        floatingActionButton = {
            // LUKA: spec nie mówi o FAB dla gościa — ukryty, gość ma przycisk „Zaloguj”.
            if (!state.isGuest) {
                ExtendedFloatingActionButton(
                    onClick = onNewPlaylist,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("Nowa playlista") },
                )
            }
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    state.isGuest -> item {
                        CenteredMessage(
                            "Zaloguj się, aby zobaczyć swoje playlisty.",
                            buttonLabel = "Zaloguj",
                            onClick = onLogin,
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    }
                    state.items.isEmpty() && state.isLoading -> item { LoadingBox(Modifier.fillParentMaxSize()) }
                    state.items.isEmpty() && state.error != null -> item {
                        ErrorScreen(state.error!!, onRetry = viewModel::retry, modifier = Modifier.fillParentMaxSize())
                    }
                    state.items.isEmpty() && state.endReached -> item {
                        CenteredMessage(
                            "Nie masz jeszcze playlist.",
                            buttonLabel = "Utwórz playlistę",
                            onClick = onNewPlaylist,
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    }
                    else -> {
                        // Błąd odświeżania przy niepustej liście — lista zostaje, komunikat nad nią.
                        state.error?.let { error -> item(key = "error") { ErrorMessage(error) } }
                        items(state.items, key = { it.id }) { playlist ->
                            PlaylistListItem(playlist, onClick = { onOpenPlaylist(playlist.id) })
                        }
                        item(key = "footer") { ListFooter(pagingState, onRetry = viewModel::loadMore) }
                    }
                }
            }
        }
    }
}

/** Formularz „Nowa playlista”; efekty zbiera ekran: Created → [onCreated], RequireLogin → [onRequireLogin]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewPlaylistScreen(
    viewModel: NewPlaylistViewModel,
    onCreated: (String) -> Unit,
    onRequireLogin: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val created by rememberUpdatedState(onCreated)
    val requireLogin by rememberUpdatedState(onRequireLogin)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is NewPlaylistEffect.Created -> created(effect.playlistId)
                NewPlaylistEffect.RequireLogin -> requireLogin()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Nowa playlista") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PlaylistFormFields(
                name = state.name,
                onNameChange = viewModel::onNameChange,
                nameError = state.nameError,
                description = state.description,
                onDescriptionChange = viewModel::onDescriptionChange,
                descriptionError = state.descriptionError,
                visibility = state.visibility,
                onVisibilityChange = viewModel::onVisibilityChange,
                enabled = !state.isSaving,
            )
            state.error?.let { ErrorMessage(it) }
            Button(onClick = viewModel::submit, enabled = !state.isSaving) {
                Text(if (state.isSaving) "Tworzenie…" else "Utwórz playlistę")
            }
        }
    }
}

/**
 * Pola nazwy, opisu i widoczności — formularz nowej playlisty i edycja w miejscu. Liczniki liczą
 * punkty kodowe; po przekroczeniu limitu pole jest oznaczone, a błąd pokazuje walidacja przy zapisie.
 */
@Composable
internal fun PlaylistFormFields(
    name: String,
    onNameChange: (String) -> Unit,
    nameError: String?,
    description: String,
    onDescriptionChange: (String) -> Unit,
    descriptionError: String?,
    visibility: Visibility,
    onVisibilityChange: (Visibility) -> Unit,
    enabled: Boolean,
) {
    val nameLength = name.codePointCount(0, name.length)
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text("Nazwa") },
        singleLine = true,
        enabled = enabled,
        isError = nameError != null || nameLength > PLAYLIST_NAME_MAX,
        supportingText = { Counter(nameLength, PLAYLIST_NAME_MAX) },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Next,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    nameError?.let { ErrorMessage(it) }
    val descriptionLength = description.codePointCount(0, description.length)
    OutlinedTextField(
        value = description,
        onValueChange = onDescriptionChange,
        label = { Text("Opis (opcjonalnie)") },
        minLines = 3,
        enabled = enabled,
        isError = descriptionError != null || descriptionLength > PLAYLIST_DESCRIPTION_MAX,
        supportingText = { Counter(descriptionLength, PLAYLIST_DESCRIPTION_MAX) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
    descriptionError?.let { ErrorMessage(it) }
    VisibilityChooser(
        selected = visibility,
        onSelect = onVisibilityChange,
        enabled = enabled,
        label = ::playlistVisibilityLabel,
        unlistedHint = PLAYLIST_UNLISTED_HINT,
    )
}

@Composable
private fun Counter(length: Int, max: Int) {
    Text("$length/$max", modifier = Modifier.semantics { contentDescription = "$length z $max znaków" })
}

/** Komunikat na środku ekranu z jednym przyciskiem (pusta lista, gość). */
@Composable
internal fun CenteredMessage(text: String, buttonLabel: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onClick) { Text(buttonLabel) }
    }
}
