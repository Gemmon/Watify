package app.watify.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ChoiceChip
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.LinkButton
import app.watify.ui.common.listPadding
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PagedState
import app.watify.ui.common.PlayingMarker
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCover
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.menu.MenuButton
import app.watify.ui.menu.WatifyLogo
import app.watify.ui.player.CurrentTrack
import app.watify.ui.player.currentTrack
import app.watify.ui.theme.action
import app.watify.ui.tracks.LoadMoreEffect
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.RowMenuItem
import app.watify.ui.tracks.RowMoreMenu
import app.watify.ui.tracks.playingState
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
    val current = currentTrack(actions.player)
    val listState = rememberLazyListState()
    LoadMoreEffect(listState, newTracks, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { WatifyLogo() },
                navigationIcon = { MenuButton() },
                actions = {
                    IconButton(onClick = onSearch) { Icon(WatIcons.Search, contentDescription = stringResource(R.string.search_title)) }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing || newTracks.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = listPadding(padding, horizontal = 0.dp),
            ) {
                when (state.isGuest) {
                    null -> item(key = "start") { LoadingBox(Modifier.fillParentMaxSize()) }
                    true -> {
                        item(key = "welcome") { Welcome(onLogin, onRegister, onBrowse) }
                        guestTracks(newTracks, current, actions, viewModel, emptyTracks)
                    }
                    false -> {
                        state.onboarding?.let { onboarding ->
                            item(key = "onboarding") { OnboardingPicker(onboarding, viewModel) }
                        }
                        items(
                            state.shelves.filterNot { it.emptyText == null && it.tracks.isNullOrEmpty() },
                            key = { it.source },
                        ) { shelf -> Shelf(shelf, current, actions) }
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
    current: CurrentTrack?,
    actions: RowActions,
    viewModel: HomeViewModel,
    emptyText: String,
) {
    item(key = "newTracks") { SectionTitle(stringResource(R.string.home_new_tracks)) }
    trackItems(
        tracks, current, actions,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Welcome(onLogin: () -> Unit, onRegister: () -> Unit, onBrowse: () -> Unit) {
    val wave = MaterialTheme.colorScheme.action
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
    ) {
        Column(
            Modifier.drawBehind { logoWaves(wave) }.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.home_welcome_to_watify), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.home_listen_to_what_people_upload))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ActionButton(onClick = onRegister) { Text(stringResource(R.string.register_title)) }
                SecondaryButton(onClick = onLogin) { Text(stringResource(R.string.login_title)) }
                LinkButton(onClick = onBrowse) { Text(stringResource(R.string.browse_title)) }
            }
        }
    }
}

/** The waves of the logo, running out of the top right corner (web/src/routes/index.tsx). */
private fun DrawScope.logoWaves(color: Color) {
    val center = Offset(size.width - 80.dp.toPx(), 80.dp.toPx())
    val line = Stroke(14.dp.toPx())
    drawCircle(color, 20.dp.toPx(), center, alpha = 0.2f)
    drawCircle(color, 52.dp.toPx(), center, alpha = 0.2f, style = line)
    drawCircle(color, 92.dp.toPx(), center, alpha = 0.14f, style = line)
    drawCircle(color, 132.dp.toPx(), center, alpha = 0.08f, style = line)
}

@Composable
private fun Shelf(shelf: ShelfUi, current: CurrentTrack?, actions: RowActions) {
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
                        isCurrent = track.id == current?.id,
                        isPlaying = track.id == current?.id && current.isPlaying,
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
private fun ShelfCard(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    menuItems: List<RowMenuItem>,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(148.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClickLabel = stringResource(rowTapLabel(isCurrent)), onClick = onClick)
            .playingState(isCurrent, isPlaying)
            .rowCustomActions(menuItems),
    ) {
        Box(Modifier.size(148.dp).clip(MaterialTheme.shapes.large)) {
            TrackCover(track.id, track.coverSmallUrl, Modifier.matchParentSize(), version = track.coverVersion)
            if (isCurrent) PlayingMarker(isPlaying, Modifier.matchParentSize(), signSize = 40.dp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) colors.primary else colors.onSurface,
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
                    ChoiceChip(
                        genre,
                        selected = genre in state.picked,
                        onClick = { viewModel.toggleGenre(genre) },
                        enabled = !state.isSaving,
                    )
                }
            }
            state.error?.let { ErrorMessage(it) }
            ActionButton(onClick = viewModel::saveGenres, enabled = state.canSave) {
                Text(if (state.isSaving) stringResource(R.string.common_saving) else stringResource(R.string.home_save_genres))
            }
        }
    }
}
