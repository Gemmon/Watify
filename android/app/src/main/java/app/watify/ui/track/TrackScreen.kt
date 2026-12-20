package app.watify.ui.track

import android.os.Build
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.watify.R
import app.watify.core.settings.ThemeChoice
import app.watify.data.tracks.AnalysisStatus
import app.watify.data.tracks.Track
import app.watify.data.tracks.Visibility
import app.watify.data.tracks.barHeights
import app.watify.player.PlaybackStatus
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCover
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.common.formatDate
import app.watify.ui.common.formatDuration
import app.watify.ui.common.visibilityLabel
import app.watify.ui.player.LocalPlayerMessages
import app.watify.ui.player.SpeedButton
import app.watify.ui.player.rememberTrackSwipeState
import app.watify.ui.player.tempoDetail
import app.watify.ui.player.trackSwipeArea
import app.watify.ui.player.trackSwipeContent
import app.watify.ui.common.TrackCountsFull
import app.watify.ui.social.LikeToggle
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.theme.action
import app.watify.ui.theme.isDark
import app.watify.ui.theme.onAction
import app.watify.ui.tracks.TrackListItem
import app.watify.ui.tracks.rowTapLabel
import app.watify.ui.upload.trackStatusLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

/** An entry of the player's "⋮" menu. */
@Immutable
data class PlayerMenuAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * A track as a full-screen player. The player fills the height of the screen; details, similar tracks
 * and comments follow below it. The chevron, "back" and pulling down all minimise it. Swiping the cover
 * sideways changes the track (P7).
 */
@Composable
fun TrackScreen(
    viewModel: TrackViewModel,
    /** Leaves the screen; the music plays on. */
    onMinimize: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    /** After "Add to queue" in the menu. */
    menuActions: List<PlayerMenuAction> = emptyList(),
    like: @Composable (Track) -> Unit = {},
    /** The like count with the user's own change in it; null shows the count the track came with (D-084). */
    likeCount: Int? = null,
    /** The owner's section and sheets, first under the player. */
    manage: @Composable (Track) -> Unit = {},
    /** Comments. */
    social: @Composable (Track) -> Unit = {},
    onPlaySimilar: (tracks: List<Track>, index: Int) -> Unit = { _, _ -> },
    /** The playback speed (D-085), for every track. */
    speed: Float = 1f,
    /** Null hides the speed button. */
    onSpeedChange: ((Float) -> Unit)? = null,
    /** The queue, first under the player (D-086). */
    queue: @Composable () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val enqueuedMessage = stringResource(R.string.queue_enqueued)
    val showMessage = LocalPlayerMessages.current
    val track = state.track
    when {
        state.notFound -> StatusFrame(onMinimize) { NotFound(onMinimize, it) }
        state.isLoading -> StatusFrame(onMinimize) { LoadingBox(it) }
        state.error != null -> StatusFrame(onMinimize) { ErrorScreen(state.error!!, onRetry = viewModel::retry, modifier = it) }
        track != null -> PlayerContent(
            track = track,
            playback = state.playback,
            onPlayPause = viewModel::onPlayPause,
            onSeek = viewModel::onSeek,
            onPrevious = viewModel::onPrevious,
            onNext = viewModel::onNext,
            onMinimize = onMinimize,
            onOpenProfile = onOpenProfile,
            menuActions = listOfNotNull(
                PlayerMenuAction(stringResource(R.string.track_add_to_queue), WatIcons.QueueAdd) {
                    viewModel.onEnqueue()
                    showMessage(enqueuedMessage)
                }.takeIf { track.isPlayable },
            ) + menuActions,
            like = like,
            likeCount = likeCount,
            manage = manage,
            social = social,
            peaks = state.peaks,
            similar = state.similar,
            onPlaySimilar = onPlaySimilar,
            speed = speed,
            onSpeedChange = onSpeedChange,
            queue = queue,
        )
    }
}

/** System bars and the cutout. The keyboard is the scrolling content's business. */
private val playerInsets: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** Loading, an error or no such track: just the top bar over it. */
@Composable
private fun StatusFrame(onMinimize: () -> Unit, content: @Composable (Modifier) -> Unit) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        StatusFrameBody(onMinimize, content)
    }
}

@Composable
private fun StatusFrameBody(onMinimize: () -> Unit, content: @Composable (Modifier) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(playerInsets),
    ) {
        PlayerTopBar(onMinimize = onMinimize, menuActions = emptyList())
        content(Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun NotFound(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.track_this_track_does_not_exist), style = MaterialTheme.typography.titleMedium)
        SecondaryButton(onClick = onBack) { Text(stringResource(R.string.playlist_go_back)) }
    }
}

/** Below this (a phone on its side) the cover would vanish. */
private val MinPlayerHeight = 440.dp

/** The screen without its state, also for previews. */
@Composable
private fun PlayerContent(
    track: Track,
    playback: PlaybackUi,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onMinimize: () -> Unit,
    onOpenProfile: (String) -> Unit,
    menuActions: List<PlayerMenuAction>,
    like: @Composable (Track) -> Unit,
    manage: @Composable (Track) -> Unit,
    social: @Composable (Track) -> Unit,
    likeCount: Int? = null,
    peaks: List<Float>? = null,
    similar: List<Track> = emptyList(),
    onPlaySimilar: (List<Track>, Int) -> Unit = { _, _ -> },
    speed: Float = 1f,
    onSpeedChange: ((Float) -> Unit)? = null,
    queue: @Composable () -> Unit = {},
) {
    val scroll = rememberScrollState()
    val dismiss = rememberDragToDismiss(scroll, onMinimize)
    val swipe = rememberTrackSwipeState(track.id, playback.canPrevious, playback.canNext, onPrevious, onNext)
    // Without a Scaffold nobody sets this, and the icons would be black on black.
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { translationY = dismiss.offset }
            .background(MaterialTheme.colorScheme.background)
            .clipToBounds(),
    ) {
        PlayerBackdrop(track)
        Column(Modifier.fillMaxSize().windowInsetsPadding(playerInsets)) {
            PlayerTopBar(onMinimize, menuActions, Modifier.dragToDismiss(dismiss))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val viewport = maxHeight
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    // Exactly the height of the view: on 360 by 640 dp every control fits, the cover takes the rest.
                    Column(
                        Modifier
                            .height(max(viewport, MinPlayerHeight))
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                    ) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .dragToDismiss(dismiss)
                                .trackSwipeArea(swipe)
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            TrackCover(
                                track.id,
                                track.coverLargeUrl,
                                isLarge = true,
                                version = track.coverVersion,
                                modifier = Modifier
                                    .trackSwipeContent(swipe)
                                    .widthIn(max = 420.dp)
                                    .aspectRatio(1f, matchHeightConstraintsFirst = true)
                                    .shadow(24.dp, MaterialTheme.shapes.large, ambientColor = Ink950, spotColor = Ink950)
                                    .clip(MaterialTheme.shapes.large),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        TitleBlock(track, likeCount ?: track.likes, onOpenProfile)
                        ActionRow(
                            speed = { onSpeedChange?.let { SpeedButton(speed, track.bpm, it) } },
                            like = { like(track) },
                        )
                        NowPlayingControls(
                            playback, onPlayPause, onSeek, onPrevious, onNext,
                            peaks = peaks,
                            unplayableLabel = stringResource(trackStatusLabel(track.status)),
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
                            .imePadding(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        manage(track)
                        queue()
                        if (similar.isNotEmpty()) SimilarTracks(similar, onPlaySimilar)
                        social(track)
                        DetailsCard(track, speed)
                    }
                }
            }
        }
    }
    }
}

/** The blurred cover (from Android 12, faded before that), running into the background colour. */
@Composable
private fun PlayerBackdrop(track: Track) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Box(Modifier.fillMaxWidth().fillMaxHeight(0.75f).clipToBounds()) {
        TrackCover(
            track.id,
            // Without the blur a photo would be too busy behind the text: the drawn cover stays.
            track.coverSmallUrl.takeIf { canBlur },
            version = track.coverVersion,
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { scaleX = 1.3f; scaleY = 1.3f }
                .then(if (canBlur) Modifier.blur(64.dp) else Modifier)
                .alpha(
                    when {
                        canBlur && dark -> 0.55f
                        canBlur -> 0.40f
                        dark -> 0.30f
                        else -> 0.20f
                    },
                ),
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to colors.background.copy(alpha = 0.15f),
                        0.6f to colors.background.copy(alpha = 0.6f),
                        1f to colors.background,
                    ),
                ),
        )
    }
}

/** Minimise and menu. Pulling it down minimises too. */
@Composable
private fun PlayerTopBar(
    onMinimize: () -> Unit,
    menuActions: List<PlayerMenuAction>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onMinimize) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.track_minimise_the_player), modifier = Modifier.size(32.dp))
        }
        Text(
            stringResource(R.string.player_now_playing),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (menuActions.isNotEmpty()) {
            MoreMenu(menuActions)
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun MoreMenu(actions: List<PlayerMenuAction>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.track_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions.forEach { action ->
                val tint = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                DropdownMenuItem(
                    text = { Text(action.label) },
                    leadingIcon = { Icon(action.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    enabled = action.enabled,
                    colors = MenuDefaults.itemColors(textColor = tint, leadingIconColor = tint),
                    onClick = {
                        expanded = false
                        action.onClick()
                    },
                )
            }
        }
    }
}

/** The title and the creator, who leads to the profile. */
@Composable
private fun TitleBlock(track: Track, likes: Int, onOpenProfile: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Text(
            track.title,
            style = MaterialTheme.typography.headlineSmall.copy(lineHeight = 1.15.em),
            fontWeight = FontWeight.Bold,
            color = colors.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            track.authorName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(MaterialTheme.shapes.small)
                .clickable(
                    enabled = track.ownerId.isNotEmpty(),
                    onClickLabel = stringResource(R.string.track_profile, track.authorName),
                    role = Role.Button,
                ) { onOpenProfile(track.ownerId) }
                .padding(vertical = 4.dp),
        )
        TrackCountsFull(track.plays, likes)
    }
}

/** The heart on the right; the left side is kept for shuffle and repeat. */
@Composable
private fun ActionRow(speed: @Composable () -> Unit, like: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 96.dp, height = 48.dp), contentAlignment = Alignment.CenterStart) { speed() }
        like()
    }
}

/** The seek bar with times, and previous, play or pause, next. Only the current track can be sought. */
@Composable
fun NowPlayingControls(
    playback: PlaybackUi,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    peaks: List<Float>? = null,
    /** Shown while the track cannot be played: its state, such as "Rejected". */
    unplayableLabel: String = "",
) {
    val durationMs = (playback.durationMs ?: 0L).coerceAtLeast(0)
    // While dragging, the bar and the time follow the finger and not the player.
    var dragMs by remember { mutableStateOf<Float?>(null) }
    // Disabled in the middle of a drag (another track): forget the drag.
    LaunchedEffect(playback.canSeek) { if (!playback.canSeek) dragMs = null }
    val positionMs = (dragMs?.toLong() ?: playback.positionMs).coerceIn(0, durationMs)
    val position = formatDuration(positionMs / 1000.0)
    val total = formatDuration(durationMs / 1000.0)
    val playbackLabel = stringResource(R.string.track_playback_position)
    val playbackState = stringResource(R.string.player_position, position, total)
    val loading = playback.isPreparing || (playback.isCurrent && playback.status == PlaybackStatus.Buffering)

    Column(modifier.fillMaxWidth()) {
        SeekSlider(
            positionMs = positionMs,
            durationMs = durationMs,
            enabled = playback.canSeek,
            peaks = peaks,
            onDrag = { dragMs = it },
            onDragEnd = {
                dragMs?.let { onSeek(it.toLong()) }
                dragMs = null
            },
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = playbackLabel
                stateDescription = playbackState
            },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS)
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Text(position, style = style, color = color)
            // Between the times, so the layout does not jump.
            Text(
                when {
                    playback.isPreparing -> stringResource(R.string.track_getting_the_track)
                    !playback.canPlay -> unplayableLabel
                    else -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = color,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            Text(total, style = style, color = color)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious, enabled = playback.canPrevious, modifier = Modifier.size(56.dp)) {
                Icon(WatIcons.Prev, contentDescription = stringResource(R.string.track_previous), modifier = Modifier.size(30.dp))
            }
            PlayPauseButton(
                active = playback.isActive,
                loading = loading,
                enabled = playback.canPlay && !playback.isPreparing,
                onClick = onPlayPause,
            )
            IconButton(onClick = onNext, enabled = playback.canNext, modifier = Modifier.size(56.dp)) {
                Icon(WatIcons.Next, contentDescription = stringResource(R.string.player_next), modifier = Modifier.size(30.dp))
            }
        }
    }
}


@Composable
private fun PlayPauseButton(active: Boolean, loading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val action = stringResource(if (active) R.string.player_pause else R.string.player_play)
    val loadingDescription = stringResource(R.string.player_loading)
    Box(contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.action,
            contentColor = MaterialTheme.colorScheme.onAction,
            // Under a see-through button the shadow shows as a grey square.
            shadowElevation = if (enabled) 6.dp else 0.dp,
            modifier = Modifier
                .size(68.dp)
                .alpha(if (enabled) 1f else 0.6f)
                .semantics {
                    contentDescription = action
                    if (loading) stateDescription = loadingDescription
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    if (active) WatIcons.Pause else WatIcons.Play,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        if (loading) {
            CircularProgressIndicator(
                Modifier.size(68.dp),
                color = MaterialTheme.colorScheme.onAction.copy(alpha = 0.6f),
                strokeWidth = 2.dp,
                trackColor = Color.Transparent,
            )
        }
    }
}

/** The waveform is the track of the slider, so dragging and TalkBack work as on any slider. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekSlider(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    peaks: List<Float>?,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = scheme.primary
    val track = scheme.outlineVariant
    val sliderColors = SliderDefaults.colors(
        thumbColor = fill,
        activeTrackColor = fill,
        inactiveTrackColor = track,
        disabledThumbColor = fill.copy(alpha = 0.5f),
        disabledActiveTrackColor = fill.copy(alpha = 0.5f),
        disabledInactiveTrackColor = track.copy(alpha = 0.5f),
    )
    Slider(
        value = positionMs.toFloat(),
        onValueChange = onDrag,
        onValueChangeFinished = onDragEnd,
        valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
        enabled = enabled,
        colors = sliderColors,
        thumb = {
            Box(
                Modifier
                    .size(16.dp)
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(if (enabled) fill else fill.copy(alpha = 0.5f)),
            )
        },
        track = { state ->
            if (peaks != null) {
                val played = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f
                Waveform(peaks, played, fill, track, Modifier.fillMaxWidth().height(40.dp))
            } else SliderDefaults.Track(
                sliderState = state,
                modifier = Modifier.height(5.dp),
                enabled = enabled,
                colors = sliderColors,
                drawStopIndicator = null,
                thumbTrackGapSize = 0.dp,
            )
        },
        modifier = modifier,
    )
}

/** The waveform as bars, the played part in [played]. */
@Composable
private fun Waveform(peaks: List<Float>, fraction: Float, played: Color, rest: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val step = 4.dp.toPx()
        val width = 2.5.dp.toPx()
        val bars = barHeights(peaks, (size.width / step).toInt())
        bars.forEachIndexed { i, height ->
            val barHeight = height * size.height
            drawRoundRect(
                color = if ((i + 0.5f) / bars.size <= fraction) played else rest,
                topLeft = Offset(i * step, (size.height - barHeight) / 2),
                size = Size(width, barHeight),
                cornerRadius = CornerRadius(width / 2),
            )
        }
    }
}

@Composable
private fun SimilarTracks(tracks: List<Track>, onPlay: (List<Track>, Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.track_more_like_this), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Column {
            tracks.forEachIndexed { index, track ->
                TrackListItem(
                    track,
                    onClick = { onPlay(tracks, index) },
                    onClickLabel = stringResource(rowTapLabel(isCurrent = false)),
                    isFirst = index == 0,
                    isLast = index == tracks.lastIndex,
                )
            }
        }
    }
}

/** What is known about the track: the description, what the analysis found, tags and dates. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsCard(track: Track, speed: Float = 1f) {
    WatCard {
        Text(stringResource(R.string.track_details), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            track.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            analysisNote(track)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            track.genre?.let { DetailRow(stringResource(R.string.browse_genre), it) }
            track.style?.let { DetailRow(stringResource(R.string.browse_style), it) }
            track.bpm?.let { bpm ->
                val tempo = tempoDetail(bpm, speed)
                DetailRow(stringResource(R.string.browse_tempo), stringResource(tempo.id, *tempo.arguments.toTypedArray()))
            }
            track.key?.let { DetailRow(stringResource(R.string.search_key), it) }
            if (track.tags.isNotEmpty()) DetailRow(stringResource(R.string.track_tags), track.tags.joinToString(", "))
            track.publishedAtMillis?.let { DetailRow(stringResource(R.string.track_published), formatDate(it)) }
            DetailRow(stringResource(R.string.common_visibility), visibilityLabel(track.visibility))
        }
    }
}

@Composable
private fun analysisNote(track: Track): String? = when {
    track.isAnalysing -> stringResource(R.string.track_working_out_the_genre_and)
    track.analysisStatus == AnalysisStatus.Failed -> stringResource(R.string.track_the_genre_and_tempo_could)
    else -> null
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS), color = MaterialTheme.colorScheme.onSurface)
    }
}

// --- Pulling down to minimise ---

/**
 * Pulling the top bar or the cover down moves the whole screen while its content is scrolled to the
 * top. Any other movement scrolls the content, so pulling the cover up still leads to the comments.
 */
@Stable
private class DragToDismissState(
    private val scroll: ScrollState,
    private val scope: CoroutineScope,
    private val fling: FlingBehavior,
    private val thresholdPx: Float,
    private val velocityThresholdPx: Float,
    private val onDismiss: () -> Unit,
) {
    var offset by mutableFloatStateOf(0f)
        private set
    private var dismissed = false

    val draggable = DraggableState { delta ->
        if (offset > 0f || (delta > 0f && scroll.value == 0)) {
            val next = offset + delta
            if (next < 0f) {
                offset = 0f
                scroll.dispatchRawDelta(-next)
            } else {
                offset = next
            }
        } else {
            scroll.dispatchRawDelta(-delta)
        }
    }

    suspend fun onStopped(velocity: Float) {
        if (dismissed) return
        when {
            offset > 0f && (offset > thresholdPx || velocity > velocityThresholdPx) -> {
                dismissed = true
                onDismiss()
            }
            offset > 0f -> animate(offset, 0f) { value, _ -> offset = value }
            abs(velocity) > 0f -> scope.launch { scroll.scroll { with(fling) { performFling(-velocity) } } }
        }
    }
}

@Composable
private fun rememberDragToDismiss(scroll: ScrollState, onDismiss: () -> Unit): DragToDismissState {
    val scope = rememberCoroutineScope()
    val fling = ScrollableDefaults.flingBehavior()
    val density = LocalDensity.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    return remember(scroll, scope, fling, density) {
        DragToDismissState(
            scroll = scroll,
            scope = scope,
            fling = fling,
            thresholdPx = with(density) { DismissThreshold.toPx() },
            velocityThresholdPx = with(density) { 1200.dp.toPx() },
            onDismiss = { currentOnDismiss() },
        )
    }
}

private val DismissThreshold: Dp = 120.dp

private fun Modifier.dragToDismiss(state: DragToDismissState): Modifier = draggable(
    state = state.draggable,
    orientation = Orientation.Vertical,
    onDragStopped = { velocity -> state.onStopped(velocity) },
)

// --- Previews ---

private val previewTrack = Track(
    id = "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f",
    title = "VU lamps at midnight",
    authorName = "Ala Kowalska",
    durationSeconds = 214.0,
    createdAtMillis = 1_764_000_000_000,
    ownerId = "u1",
    visibility = Visibility.Private,
    genre = "Electronic",
    bpm = 124.0,
)

private val previewPeaks = List(200) { i -> 0.3f + 0.6f * kotlin.math.abs(kotlin.math.sin(i / 7f)) }

@Composable
internal fun TrackPreviewContent(playback: PlaybackUi, liked: Boolean = true) {
    PlayerContent(
        track = previewTrack,
        playback = playback,
        onPlayPause = {},
        onSeek = {},
        onPrevious = {},
        onNext = {},
        onMinimize = {},
        onOpenProfile = {},
        menuActions = listOf(PlayerMenuAction(stringResource(R.string.track_add_to_queue), WatIcons.QueueAdd) {}),
        like = { LikeToggle(liked = liked, enabled = true, onToggle = {}) },
        manage = {},
        social = {},
        peaks = previewPeaks,
    )
}

internal val previewPlaying = PlaybackUi(
    isCurrent = true,
    status = PlaybackStatus.Playing,
    positionMs = 81_000,
    durationMs = 214_000,
    isActive = true,
    canSeek = true,
    canPrevious = true,
    canNext = true,
)

@Preview(name = "Player, light", widthDp = 411, heightDp = 891)
@Composable
private fun TrackLightPreview() {
    WatifyTheme(ThemeChoice.Light) { TrackPreviewContent(previewPlaying) }
}

@Preview(name = "Player, dark", widthDp = 411, heightDp = 891)
@Composable
private fun TrackDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { TrackPreviewContent(previewPlaying) }
}

@Preview(name = "Player, small screen", widthDp = 360, heightDp = 640)
@Composable
private fun TrackSmallPreview() {
    WatifyTheme(ThemeChoice.Light) { TrackPreviewContent(PlaybackUi(durationMs = 214_000), liked = false) }
}

/** 360 by 640 dp without the status bar and the navigation bar. */
@Preview(name = "Player, LG-M250 without bars", widthDp = 360, heightDp = 568)
@Composable
private fun TrackLgPreview() {
    WatifyTheme(ThemeChoice.Dark) { TrackPreviewContent(previewPlaying) }
}
