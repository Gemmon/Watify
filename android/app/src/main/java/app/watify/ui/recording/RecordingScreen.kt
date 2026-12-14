package app.watify.ui.recording

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import android.os.Build
import androidx.compose.animation.core.animate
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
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
import app.watify.core.settings.ThemeChoice
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import app.watify.player.PlaybackStatus
import app.watify.ui.common.Cover
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.UNLISTED_HINT
import app.watify.ui.common.VisibilityBadge
import app.watify.ui.common.WatCard
import app.watify.ui.common.WatIcons
import app.watify.ui.common.formatDate
import app.watify.ui.common.formatDuration
import app.watify.ui.common.formatSize
import app.watify.ui.player.ENQUEUED_MESSAGE
import app.watify.ui.player.LocalPlayerMessages
import app.watify.ui.social.LikeToggle
import app.watify.ui.theme.Accent400
import app.watify.ui.theme.Ink200
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.theme.isDark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Pozycja menu „⋮” odtwarzacza (Dodaj do playlisty, Edytuj, Usuń… — składa je WatifyNavHost). */
@Immutable
data class PlayerMenuAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    /** Czerwony tekst (np. „Usuń nagranie”). */
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Etap 7: ekran nagrania jako pełnoekranowy odtwarzacz (styl Spotify / YT Music). Część „odtwarzacz” (okładka,
 * tytuł, akcje, postęp, kontrolki) wypełnia wysokość ekranu; ocena, komentarze i szczegóły są niżej po przewinięciu.
 * Minimalizacja: chevron, systemowe „wstecz” albo przeciągnięcie w dół za nagłówek / okładkę → [onMinimize].
 */
@Composable
fun RecordingScreen(
    viewModel: RecordingViewModel,
    /** Zminimalizuj odtwarzacz (popBackStack) — muzyka gra dalej. */
    onMinimize: () -> Unit,
    /** Profil autora (ProfileRoute). */
    onOpenProfile: (String) -> Unit = {},
    /** Arkusz kolejki (ten sam co z mini-odtwarzacza); null — bez ikony kolejki w pasku. */
    onOpenQueue: (() -> Unit)? = null,
    /** Pozycje menu „⋮” po „Dodaj do kolejki” (Dodaj do playlisty, Edytuj / Usuń nagranie). */
    menuActions: List<PlayerMenuAction> = emptyList(),
    /** Serduszko w wierszu akcji (LikeButton). */
    like: @Composable (Recording) -> Unit = {},
    /** Formularz edycji, okno potwierdzenia usunięcia i arkusz playlist — pierwszy pod odtwarzaczem. */
    manage: @Composable (Recording) -> Unit = {},
    /** Ocena i komentarze pod odtwarzaczem. */
    social: @Composable (Recording) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val showMessage = LocalPlayerMessages.current
    val recording = state.recording
    when {
        state.notFound -> StatusFrame(onMinimize) { NotFound(onMinimize, it) }
        state.isLoading -> StatusFrame(onMinimize) { LoadingBox(it) }
        state.error != null -> StatusFrame(onMinimize) { ErrorScreen(state.error!!, onRetry = viewModel::retry, modifier = it) }
        recording != null -> PlayerContent(
            recording = recording,
            playback = state.playback,
            onPlayPause = viewModel::onPlayPause,
            onSeek = viewModel::onSeek,
            onPrevious = viewModel::onPrevious,
            onNext = viewModel::onNext,
            onMinimize = onMinimize,
            onOpenProfile = onOpenProfile,
            onOpenQueue = onOpenQueue,
            menuActions = listOf(
                PlayerMenuAction("Dodaj do kolejki", WatIcons.QueueAdd) {
                    viewModel.onEnqueue()
                    showMessage(ENQUEUED_MESSAGE)
                },
            ) + menuActions,
            like = like,
            manage = manage,
            social = social,
        )
    }
}

/** Wstawki ekranu odtwarzacza: paski systemu i wycięcie (bez klawiatury — tę obsługuje przewijana treść). */
private val playerInsets: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** Ładowanie / błąd / brak nagrania: sam pasek z chevronem nad treścią. */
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
        Text("Nie ma takiego nagrania.", style = MaterialTheme.typography.titleMedium)
        SecondaryButton(onClick = onBack) { Text("Wróć") }
    }
}

/** Najmniejsza wysokość części „odtwarzacz” (np. poziomo) — niżej okładka znikałaby całkiem. */
private val MinPlayerHeight = 440.dp

/** Bezstanowy ekran odtwarzacza (także do podglądu). */
@Composable
private fun PlayerContent(
    recording: Recording,
    playback: PlaybackUi,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onMinimize: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenQueue: (() -> Unit)?,
    menuActions: List<PlayerMenuAction>,
    like: @Composable (Recording) -> Unit,
    manage: @Composable (Recording) -> Unit,
    social: @Composable (Recording) -> Unit,
) {
    // Ekran nie ma Scaffold/Surface — bez tego ikony (chevron, kolejka, „⋮”, Poprzednie/Następne) są domyślnie czarne.
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        PlayerContentBody(recording = recording, playback = playback, onPlayPause = onPlayPause, onSeek = onSeek, onPrevious = onPrevious, onNext = onNext, onMinimize = onMinimize, onOpenProfile = onOpenProfile, onOpenQueue = onOpenQueue, menuActions = menuActions, like = like, manage = manage, social = social)
    }
}

@Composable
private fun PlayerContentBody(
    recording: Recording,
    playback: PlaybackUi,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onMinimize: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenQueue: (() -> Unit)?,
    menuActions: List<PlayerMenuAction>,
    like: @Composable (Recording) -> Unit,
    manage: @Composable (Recording) -> Unit,
    social: @Composable (Recording) -> Unit,
) {
    val scroll = rememberScrollState()
    val dismiss = rememberDragToDismiss(scroll, onMinimize)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { translationY = dismiss.offset }
            .background(MaterialTheme.colorScheme.background)
            .clipToBounds(),
    ) {
        PlayerBackdrop(recording.id)
        Column(Modifier.fillMaxSize().windowInsetsPadding(playerInsets)) {
            PlayerTopBar(onMinimize, menuActions, Modifier.dragToDismiss(dismiss), onOpenQueue = onOpenQueue)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val viewport = maxHeight
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    // Część „odtwarzacz” — dokładnie wysokość widoku: na 360×640 dp wszystko do kontrolek bez
                    // przewijania; okładka bierze to, co zostaje.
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
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Cover(
                                recording.id,
                                Modifier
                                    .widthIn(max = 420.dp)
                                    .aspectRatio(1f, matchHeightConstraintsFirst = true)
                                    .shadow(24.dp, MaterialTheme.shapes.large, ambientColor = Ink950, spotColor = Ink950)
                                    .clip(MaterialTheme.shapes.large),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        TitleBlock(recording, onOpenProfile)
                        ActionRow { like(recording) }
                        NowPlayingControls(playback, onPlayPause, onSeek, onPrevious, onNext)
                        Spacer(Modifier.height(12.dp))
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
                            .imePadding(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        manage(recording)
                        social(recording)
                        DetailsCard(recording)
                    }
                }
            }
        }
    }
}

/**
 * Tło: rozmyta okładka (jak `blur-3xl` w webie; `Modifier.blur` od Androida 12 — niżej sama przygaszona okładka),
 * przechodząca w kolor tła ekranu.
 */
@Composable
private fun PlayerBackdrop(seed: String) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Box(Modifier.fillMaxWidth().fillMaxHeight(0.75f).clipToBounds()) {
        Cover(
            seed,
            Modifier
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

/** Pasek: chevron w dół (minimalizacja), kolejka i menu „⋮”. Za pasek można też przeciągnąć w dół. */
@Composable
private fun PlayerTopBar(
    onMinimize: () -> Unit,
    menuActions: List<PlayerMenuAction>,
    modifier: Modifier = Modifier,
    onOpenQueue: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onMinimize) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Zminimalizuj odtwarzacz", modifier = Modifier.size(32.dp))
        }
        Text(
            "Odtwarzacz",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (onOpenQueue != null) {
            // IconButton: cel 48 dp, kolor z LocalContentColor ekranu.
            IconButton(onClick = onOpenQueue) {
                Icon(WatIcons.Queue, contentDescription = "Kolejka")
            }
        }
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
            Icon(Icons.Filled.MoreVert, contentDescription = "Więcej opcji")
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

/** Tytuł krojem display (do 2 wierszy) i twórca jako link do profilu. */
@Composable
private fun TitleBlock(recording: Recording, onOpenProfile: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Text(
            recording.title,
            style = MaterialTheme.typography.headlineSmall.copy(lineHeight = 1.15.em),
            fontWeight = FontWeight.Bold,
            color = colors.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            recording.authorName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(MaterialTheme.shapes.small)
                .clickable(
                    enabled = recording.ownerId.isNotEmpty(),
                    onClickLabel = "Profil: ${recording.authorName}",
                    role = Role.Button,
                ) { onOpenProfile(recording.ownerId) }
                .padding(vertical = 4.dp),
        )
    }
}

/** Wiersz akcji: z lewej zarezerwowane (puste) miejsce na losowanie i zapętlanie, z prawej serduszko. */
@Composable
private fun ActionRow(like: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(width = 96.dp, height = 48.dp)) // losowanie, zapętlanie (później)
        like()
    }
}

/**
 * Kontrolki odtwarzania: pasek postępu (przewijanie tylko bieżącego utworu, [PlaybackUi.canSeek]) z czasami pod nim,
 * a niżej Poprzednie / duży Play-Pauza (Pauza ⇔ [PlaybackUi.isActive]) / Następne (PN11–PN13).
 */
@Composable
fun NowPlayingControls(
    playback: PlaybackUi,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val durationMs = (playback.durationMs ?: 0L).coerceAtLeast(0)
    // W trakcie przeciągania suwak (i licznik) pokazują pozycję z palca, nie z odtwarzacza.
    var dragMs by remember { mutableStateOf<Float?>(null) }
    // Suwak wyłączony w trakcie przeciągania (np. zmiana utworu) — porzucamy przeciąganie.
    LaunchedEffect(playback.canSeek) { if (!playback.canSeek) dragMs = null }
    val positionMs = (dragMs?.toLong() ?: playback.positionMs).coerceIn(0, durationMs)
    val position = formatDuration(positionMs / 1000.0)
    val total = formatDuration(durationMs / 1000.0)
    val loading = playback.isPreparing || (playback.isCurrent && playback.status == PlaybackStatus.Buffering)

    Column(modifier.fillMaxWidth()) {
        SeekSlider(
            positionMs = positionMs,
            durationMs = durationMs,
            enabled = playback.canSeek,
            onDrag = { dragMs = it },
            onDragEnd = {
                dragMs?.let { onSeek(it.toLong()) }
                dragMs = null
            },
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "Pozycja odtwarzania"
                stateDescription = "$position z $total"
            },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS)
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Text(position, style = style, color = color)
            // Komunikat między czasami — bez przesuwania układu (okładka nie „skacze”).
            Text(
                if (playback.isPreparing) "Przygotowywanie odtwarzacza…" else "",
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
                Icon(WatIcons.Prev, contentDescription = "Poprzednie", modifier = Modifier.size(30.dp))
            }
            PlayPauseButton(
                active = playback.isActive,
                loading = loading,
                enabled = !playback.isPreparing,
                onClick = onPlayPause,
            )
            IconButton(onClick = onNext, enabled = playback.canNext, modifier = Modifier.size(56.dp)) {
                Icon(WatIcons.Next, contentDescription = "Następne", modifier = Modifier.size(30.dp))
            }
        }
    }
}

/** Duży okrągły przycisk 68 dp: bg-accent-400, ikona ink-950 (jak `PlayPauseButton` w webie). */
@Composable
private fun PlayPauseButton(active: Boolean, loading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = Accent400,
            contentColor = Ink950,
            shadowElevation = 6.dp,
            modifier = Modifier
                .size(68.dp)
                .alpha(if (enabled) 1f else 0.6f)
                .semantics {
                    contentDescription = if (active) "Pauza" else "Odtwórz"
                    if (loading) stateDescription = "Wczytywanie"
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
                color = Ink950.copy(alpha = 0.6f),
                strokeWidth = 2.dp,
                trackColor = Color.Transparent,
            )
        }
    }
}

/** Pasek przewijania w stylu `.seek` z webu: tor 5 dp, wypełnienie akcentem, gałka 16 dp z białą obwódką. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekSlider(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = scheme.primary
    val track = if (scheme.isDark) Color.White.copy(alpha = 0.15f) else Ink200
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
            SliderDefaults.Track(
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

/** Szczegóły pod oceną i komentarzami: data, rozmiar, widoczność (+ podpowiedź o niepublicznym). */
@Composable
private fun DetailsCard(recording: Recording) {
    val colors = MaterialTheme.colorScheme
    WatCard {
        Text("Szczegóły", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DetailRow("Dodano", formatDate(recording.createdAtMillis))
            DetailRow("Rozmiar", formatSize(recording.sizeBytes))
            if (recording.visibility == Visibility.Unlisted) {
                Row(
                    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Widoczność", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                    VisibilityBadge()
                }
                Text(UNLISTED_HINT, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            } else {
                DetailRow("Widoczność", "Publiczne")
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS), color = MaterialTheme.colorScheme.onSurface)
    }
}

// --- Przeciągnięcie w dół = minimalizacja ---

/**
 * Stan gestu „przeciągnij w dół, aby zminimalizować” (za pasek i okładkę). Ruch w dół przy treści przewiniętej
 * na sam początek przesuwa cały ekran ([offset]); w każdej innej sytuacji delta idzie do przewijania, więc
 * przeciąganie w górę za okładkę nadal przewija ekran do komentarzy.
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

// --- Podgląd (bezstanowa część; okładka z id z tabeli CV) ---

private val previewRecording = Recording(
    id = "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f",
    title = "Lampy VU o północy",
    authorName = "Ala Kowalska",
    durationSeconds = 214.0,
    sizeBytes = 5_200_000,
    createdAtMillis = 1_764_000_000_000,
    ownerId = "u1",
    visibility = Visibility.Unlisted,
)

@Composable
internal fun RecordingPreviewContent(playback: PlaybackUi, liked: Boolean = true) {
    PlayerContent(
        recording = previewRecording,
        playback = playback,
        onPlayPause = {},
        onSeek = {},
        onPrevious = {},
        onNext = {},
        onMinimize = {},
        onOpenProfile = {},
        onOpenQueue = {},
        menuActions = listOf(PlayerMenuAction("Dodaj do kolejki", WatIcons.QueueAdd) {}),
        like = { LikeToggle(liked = liked, count = if (liked) 13 else 12, enabled = true, onToggle = {}) },
        manage = {},
        social = {},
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

@Preview(name = "Odtwarzacz — jasny", widthDp = 411, heightDp = 891)
@Composable
private fun RecordingLightPreview() {
    WatifyTheme(ThemeChoice.Light) { RecordingPreviewContent(previewPlaying) }
}

@Preview(name = "Odtwarzacz — ciemny", widthDp = 411, heightDp = 891)
@Composable
private fun RecordingDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { RecordingPreviewContent(previewPlaying) }
}

@Preview(name = "Odtwarzacz — mały ekran", widthDp = 360, heightDp = 640)
@Composable
private fun RecordingSmallPreview() {
    WatifyTheme(ThemeChoice.Light) { RecordingPreviewContent(PlaybackUi(durationMs = 214_000), liked = false) }
}

/** LG-M250: 360×640 dp minus pasek stanu (24 dp) i nawigacji (48 dp) — podgląd nie ma wstawek systemu. */
@Preview(name = "Odtwarzacz — LG-M250 bez pasków", widthDp = 360, heightDp = 568)
@Composable
private fun RecordingLgPreview() {
    WatifyTheme(ThemeChoice.Dark) { RecordingPreviewContent(previewPlaying) }
}
