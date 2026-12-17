package app.watify.ui.home

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.data.home.HomeRepository
import app.watify.data.tracks.Track
import app.watify.player.queue.ListenSource
import app.watify.player.queue.enqueue
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PagedState
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCover
import app.watify.ui.common.WatCard
import app.watify.ui.menu.MenuButton
import app.watify.ui.menu.WatifyLogo
import app.watify.ui.player.currentTrackId
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.RowMoreMenu
import app.watify.ui.tracks.rowCustomActions
import app.watify.ui.tracks.rowTapLabel
import app.watify.ui.tracks.trackItems
import app.watify.ui.tracks.trackMenuItems
import app.watify.ui.tracks.withoutBlocked
import kotlinx.coroutines.flow.filter
import okio.source

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    viewModel: HomeViewModel,
    actions: RowActions,
    onSearch: () -> Unit,
    onBrowse: () -> Unit,
    onLogin: () -> Unit,
    onRegister: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val emptyTracks = stringResource(R.string.home_there_are_no_tracks_yet)
    val newTracks = withoutBlocked(state.newTracks)
    val currentId = currentTrackId(actions.player)
    val listState = rememberLazyListState()
    LoadMoreEffect(listState, newTracks, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { WatifyLogo() },
                navigationIcon = { MenuButton() },
                actions = {
                    IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search_title)) }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing || newTracks.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                when (state.isGuest) {
                    null -> item(key = "start") { LoadingBox(Modifier.fillParentMaxSize()) }
                    true -> {
                        item(key = "welcome") { Welcome(onLogin, onRegister, onBrowse) }
                        guestTracks(newTracks, currentId, actions, viewModel, emptyTracks)
                    }
                    false -> {
                        state.onboarding?.let { onboarding ->
                            item(key = "onboarding") { OnboardingPicker(onboarding, viewModel) }
                        }
                        items(
                            state.shelves.filterNot { it.emptyText.isEmpty() && it.tracks.isNullOrEmpty() },
                            key = { it.source },
                        ) { shelf -> Shelf(shelf, currentId, actions) }
                        item(key = "browse") {
                            SecondaryButton(onClick = onBrowse, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.home_browse_all_tracks)) }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.guestTracks(
    tracks: PagedState<Track>,
    currentId: String?,
    actions: RowActions,
    viewModel: HomeViewModel,
    emptyText: String,
) {
    item(key = "newTracks") { SectionTitle(stringResource(R.string.home_new_tracks)) }
    trackItems(
        tracks, currentId, actions,
        emptyText = emptyText,
        listenSource = ListenSource.SEARCH,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        horizontalPadding = 16.dp,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
    )
}

@Composable
private fun Welcome(onLogin: () -> Unit, onRegister: () -> Unit, onBrowse: () -> Unit) {
    WatCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.home_welcome_to_watify), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.home_listen_to_what_people_upload))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onRegister) { Text(stringResource(R.string.register_title)) }
                SecondaryButton(onClick = onLogin) { Text(stringResource(R.string.login_title)) }
                LinkButton(onClick = onBrowse) { Text(stringResource(R.string.browse_title)) }
            }
        }
    }
}

@Composable
private fun Shelf(shelf: ShelfUi, currentId: String?, actions: RowActions) {
    val blocked = LocalBlockedUsers.current
    val tracks = shelf.tracks?.filter { it.ownerId !in blocked }
    Column(Modifier.padding(bottom = 12.dp)) {
        SectionTitle(stringResource(shelf.title.id, *shelf.title.arguments.toTypedArray()))
        shelf.error?.let { ErrorMessage(it, Modifier.padding(horizontal = 16.dp)) }
        when {
            tracks == null -> if (shelf.error == null) LoadingBox(Modifier.fillMaxWidth().height(160.dp))
            tracks.isEmpty() -> Text(
                shelf.emptyText?.let { stringResource(it.id, *it.arguments.toTypedArray()) }.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                    ShelfCard(
                        track,
                        isCurrent = track.id == currentId,
                        menuItems = trackMenuItems(
                            track,
                            actions.onOpenTrack,
                            onEnqueue = actions.player?.let { p -> { t -> p.enqueue(t, shelf.source) } },
                            onAddToPlaylist = actions.onAddToPlaylist,
                            onOpenProfile = actions.onOpenProfile,
                        ),
                        onClick = {
                            actions.player?.onRowTap(tracks, index, shelf.source, openPlayer = actions.onOpenTrack)
                                ?: actions.onOpenTrack(track.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfCard(track: Track, isCurrent: Boolean, menuItems: List<RowMenuItem>, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(148.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = stringResource(rowTapLabel(isCurrent)), onClick = onClick)
            .rowCustomActions(menuItems),
    ) {
        TrackCover(
            track.id, track.coverSmallUrl,
            Modifier
                .size(148.dp)
                .clip(MaterialTheme.shapes.medium)
                .then(if (isCurrent) Modifier.border(2.dp, colors.tertiary, MaterialTheme.shapes.medium) else Modifier),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) colors.tertiary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track.authorName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RowMoreMenu(track.title, menuItems)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingPicker(state: OnboardingUi, viewModel: HomeViewModel) {
    WatCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.home_what_do_you_like_to),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.home_pick_at_least, HomeRepository.MIN_GENRES))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.genres.forEach { genre ->
                    FilterChip(
                        selected = genre in state.picked,
                        onClick = { viewModel.toggleGenre(genre) },
                        enabled = !state.isSaving,
                        label = { Text(genre) },
                    )
                }
            }
            state.error?.let { ErrorMessage(it) }
            Button(onClick = viewModel::saveGenres, enabled = state.canSave) {
                Text(if (state.isSaving) stringResource(R.string.common_saving) else stringResource(R.string.home_save_genres))
            }
        }
    }
}
