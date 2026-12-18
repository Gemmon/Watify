package app.watify.ui.playlists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistVisibility
import app.watify.ui.common.ActionButton
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.OwnListViewModel
import app.watify.ui.common.PLAYLIST_TITLE_MAX
import app.watify.ui.common.PlaylistListItem
import app.watify.ui.common.PlaylistVisibilityChooser
import app.watify.ui.common.WatIcons
import app.watify.ui.common.codePointLength
import app.watify.ui.menu.BackButton
import app.watify.ui.menu.MenuButton
import app.watify.ui.theme.action
import app.watify.ui.theme.onAction
import app.watify.ui.tracks.FlashSnackbarEffect
import app.watify.ui.tracks.ListFooter
import app.watify.ui.tracks.LoadMoreEffect

/** The signed-in user's own playlists. [flash] shows once, then [onFlashShown]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyPlaylistsScreen(
    viewModel: OwnListViewModel<Playlist>,
    onOpenPlaylist: (String) -> Unit,
    onNewPlaylist: () -> Unit,
    onLogin: () -> Unit,
    flash: String?,
    onFlashShown: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val list = state.list
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LoadMoreEffect(listState, list, onLoadMore = viewModel::loadMore)
    FlashSnackbarEffect(snackbar, flash, onFlashShown)

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.menu_library)) }, navigationIcon = { MenuButton() })
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (!state.isGuest) {
                ExtendedFloatingActionButton(
                    onClick = onNewPlaylist,
                    containerColor = MaterialTheme.colorScheme.action,
                    contentColor = MaterialTheme.colorScheme.onAction,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.menu_new_playlist)) },
                )
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = list.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // Room for the button, so it does not cover the last playlist.
                contentPadding = listPadding(padding, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    state.isGuest -> item {
                        CenteredMessage(stringResource(R.string.playlist_log_in_to_see_your), Modifier.fillParentMaxSize(), stringResource(R.string.login_title), onLogin, WatIcons.Playlists)
                    }
                    list.items.isEmpty() && list.error != null -> item {
                        ErrorScreen(list.error, onRetry = viewModel::retry, modifier = Modifier.fillParentMaxSize())
                    }
                    list.items.isEmpty() && list.endReached -> item {
                        CenteredMessage(
                            stringResource(R.string.playlist_you_have_no_playlists_yet), Modifier.fillParentMaxSize(), stringResource(R.string.playlist_create_a_playlist), onNewPlaylist,
                            WatIcons.Playlists,
                        )
                    }
                    list.items.isEmpty() -> item { LoadingBox(Modifier.fillParentMaxSize()) }
                    else -> {
                        list.error?.let { error -> item(key = "error") { ErrorMessage(error) } }
                        items(list.items, key = { it.id }, contentType = { "playlist" }) { playlist ->
                            PlaylistListItem(playlist, onClick = { onOpenPlaylist(playlist.id) })
                        }
                        item(key = "footer") { ListFooter(list, onRetry = viewModel::loadMore) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewPlaylistScreen(
    viewModel: NewPlaylistViewModel,
    onCreated: (String) -> Unit,
    onRequireLogin: () -> Unit,
    onRequireTerms: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val created by rememberUpdatedState(onCreated)
    val requireLogin by rememberUpdatedState(onRequireLogin)
    val requireTerms by rememberUpdatedState(onRequireTerms)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is NewPlaylistEffect.Created -> created(effect.playlistId)
                NewPlaylistEffect.RequireLogin -> requireLogin()
                NewPlaylistEffect.RequireTerms -> requireTerms()
            }
        }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.menu_new_playlist)) }, navigationIcon = { BackButton(onBack) }) },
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
                title = state.title,
                onTitleChange = viewModel::onTitleChange,
                titleError = state.titleError,
                visibility = state.visibility,
                onVisibilityChange = viewModel::onVisibilityChange,
                enabled = !state.isSaving,
            )
            state.error?.let { ErrorMessage(it) }
            ActionButton(onClick = viewModel::submit, enabled = !state.isSaving) {
                Text(if (state.isSaving) stringResource(R.string.playlist_creating) else stringResource(R.string.playlist_create_playlist))
            }
        }
    }
}

/** Title and visibility, for a new playlist and for changing one. */
@Composable
internal fun PlaylistFormFields(
    title: String,
    onTitleChange: (String) -> Unit,
    titleError: String?,
    visibility: PlaylistVisibility,
    onVisibilityChange: (PlaylistVisibility) -> Unit,
    enabled: Boolean,
) {
    val length = title.codePointLength()
    OutlinedTextField(
        value = title,
        onValueChange = onTitleChange,
        label = { Text(stringResource(R.string.playlist_title)) },
        singleLine = true,
        enabled = enabled,
        isError = titleError != null || length > PLAYLIST_TITLE_MAX,
        supportingText = { Text(titleError ?: stringResource(R.string.common_character_count, length, PLAYLIST_TITLE_MAX)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
    PlaylistVisibilityChooser(selected = visibility, onSelect = onVisibilityChange, enabled = enabled)
}
