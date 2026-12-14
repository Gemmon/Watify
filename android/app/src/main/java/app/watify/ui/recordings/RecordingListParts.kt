package app.watify.ui.recordings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import app.watify.ui.player.ENQUEUED_MESSAGE
import app.watify.ui.player.LocalPlayerMessages
import app.watify.ui.player.PlayerViewModel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.watify.core.settings.ThemeChoice
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import app.watify.ui.common.Cover
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.VisibilityBadge
import app.watify.ui.common.WatIcons
import app.watify.ui.common.formatAverage
import app.watify.ui.common.formatDate
import app.watify.ui.common.formatDuration
import app.watify.ui.common.ratingsLabel
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.WatifyTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

// Części wspólne list nagrań (najnowsze, ranking, wyszukiwarka, profil); menu „⋮” także dla wpisów playlisty.

/** Ile elementów przed końcem listy zaczynamy doładowywać kolejną stronę. */
private const val LOAD_MORE_THRESHOLD = 5

private val CoverSize = 48.dp

/**
 * Kształt wiersza „tracklisty” (lista jako jedna zaokrąglona karta z liniami między wierszami, jak
 * `RecordingList` w webie): pierwszy wiersz ma zaokrąglone górne rogi, ostatni — dolne.
 */
internal fun trackListShape(isFirst: Boolean, isLast: Boolean): Shape {
    val r = 16.dp
    return RoundedCornerShape(
        topStart = if (isFirst) r else 0.dp,
        topEnd = if (isFirst) r else 0.dp,
        bottomStart = if (isLast) r else 0.dp,
        bottomEnd = if (isLast) r else 0.dp,
    )
}

/** Etykieta akcji kliknięcia wiersza dla TalkBack (RT): bieżący utwór otwiera odtwarzacz, inny — gra. */
internal fun rowTapLabel(isCurrent: Boolean): String = if (isCurrent) "Otwórz odtwarzacz" else "Odtwórz"

/**
 * Pozycja menu „⋮” wiersza; ta sama lista służy jako `customActions` wiersza (TalkBack). [enabled] = false —
 * pozycja widoczna w menu, ale wyszarzona i pominięta w akcjach dostępności. [dividerBefore] — linia nad pozycją
 * (np. akcje właściciela playlisty pod akcjami nagrania).
 */
internal data class RowMenuItem(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val dividerBefore: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Pozycje menu nagrania na liście (RT): Otwórz nagranie, Dodaj do kolejki (z [onEnqueue]; Snackbar „Dodano do
 * kolejki” przez [LocalPlayerMessages]), Dodaj do playlisty (z [onAddToPlaylist] — tylko zalogowany), Profil twórcy
 * (z [onOpenProfile] i niepustym `ownerId`).
 */
@Composable
internal fun recordingMenuItems(
    recording: Recording,
    onOpenRecording: (String) -> Unit,
    onEnqueue: ((Recording) -> Unit)?,
    onAddToPlaylist: ((String) -> Unit)?,
    onOpenProfile: ((String) -> Unit)?,
): List<RowMenuItem> {
    val showMessage = LocalPlayerMessages.current
    return buildList {
        add(RowMenuItem("Otwórz nagranie", Icons.Default.Info) { onOpenRecording(recording.id) })
        if (onEnqueue != null) {
            add(
                RowMenuItem("Dodaj do kolejki", WatIcons.QueueAdd) {
                    onEnqueue(recording)
                    showMessage(ENQUEUED_MESSAGE)
                },
            )
        }
        if (onAddToPlaylist != null) {
            add(RowMenuItem("Dodaj do playlisty", WatIcons.Playlists) { onAddToPlaylist(recording.id) })
        }
        if (onOpenProfile != null && recording.ownerId.isNotEmpty()) {
            add(RowMenuItem("Profil twórcy", Icons.Default.Person) { onOpenProfile(recording.ownerId) })
        }
    }
}

/** Pozycje menu jako akcje dostępności wiersza (tylko dostępne teraz). */
internal fun Modifier.rowCustomActions(items: List<RowMenuItem>): Modifier {
    val actions = items.filter { it.enabled }.map { item ->
        CustomAccessibilityAction(item.label) {
            item.onClick()
            true
        }
    }
    return if (actions.isEmpty()) this else semantics { customActions = actions }
}

/** Przycisk „⋮” (48 dp, „Więcej: {tytuł}”) z menu [items]; pusta lista — nic. */
@Composable
internal fun RowMoreMenu(title: String, items: List<RowMenuItem>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = "Więcej: $title",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                if (item.dividerBefore) HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(item.label) },
                    leadingIcon = { Icon(item.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    enabled = item.enabled,
                    onClick = {
                        expanded = false
                        item.onClick()
                    },
                )
            }
        }
    }
}

/**
 * Wiersz tracklisty: okładka, tytuł, twórca, data (albo ocena w rankingu), czas trwania; znaczek „Niepubliczne”
 * dla `unlisted`. [position] (ranking) — duży numer miejsca przed okładką, pierwsza trójka w kolorze akcentu.
 * Dotknięcie wiersza → [onClick] (z odtwarzaczem: RT — gra albo otwiera odtwarzacz; [onClickLabel] dla TalkBack,
 * zob. [rowTapLabel]). Nazwa autora (z [onAuthorClick]) to osobny cel dotyku. [menuItems] — menu „⋮” i te same
 * pozycje jako `customActions` wiersza.
 *
 * [isFirst] / [isLast] — położenie w grupie (zaokrąglenia i linia oddzielająca, [trackListShape]).
 * [isCurrent] — wyróżnienie bieżącego utworu kolejki (tytuł w kolorze akcentu, znacznik na okładce).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordingListItem(
    recording: Recording,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    position: Int? = null,
    /** Nazwa autora jako osobny cel dotyku → profil (`ownerId`); null = sam tekst. */
    onAuthorClick: ((String) -> Unit)? = null,
    isCurrent: Boolean = false,
    menuItems: List<RowMenuItem> = emptyList(),
    isFirst: Boolean = true,
    isLast: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val shape = trackListShape(isFirst, isLast)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .clickable(onClickLabel = onClickLabel, onClick = onClick)
            .rowCustomActions(menuItems),
    ) {
        if (!isFirst) HorizontalDivider(color = colors.outlineVariant)
        Row(
            Modifier
                .heightIn(min = 64.dp)
                .padding(start = 12.dp, end = if (menuItems.isEmpty()) 12.dp else 0.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (position != null) PositionNumber(position)
            RowCover(recording.id, isCurrent)
            Column(Modifier.weight(1f)) {
                Text(
                    recording.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) colors.tertiary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Na wąskim ekranie znaczek w wierszu meta (w webie obok tytułu) — tytuł zostaje czytelny.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    AuthorName(recording, onAuthorClick)
                    if (position != null) {
                        RatingBadge(recording)
                    } else {
                        Text(
                            formatDate(recording.createdAtMillis),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    if (recording.visibility == Visibility.Unlisted) VisibilityBadge()
                }
            }
            Text(
                formatDuration(recording.durationSeconds),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            RowMoreMenu(recording.title, menuItems)
        }
    }
}

/**
 * Wiersz nagrania na ekranie listy (Najnowsze, ranking, wyszukiwarka, profil). Z [player]: dotknięcie →
 * `onRowTap(items, index, openPlayer = onOpenRecording)` (RT), w menu „Dodaj do kolejki”. Bez [player]
 * (podgląd) — dotknięcie otwiera nagranie.
 */
@Composable
internal fun PlayableRecordingRow(
    items: List<Recording>,
    index: Int,
    player: PlayerViewModel?,
    currentId: String?,
    onOpenRecording: (String) -> Unit,
    /** Profil twórcy — nazwa autora jako cel dotyku i pozycja menu; null (np. na profilu twórcy) — bez obu. */
    onOpenProfile: ((String) -> Unit)?,
    onAddToPlaylist: ((String) -> Unit)?,
    position: Int? = null,
) {
    val recording = items[index]
    val isCurrent = currentId == recording.id
    RecordingListItem(
        recording,
        onClick = {
            if (player != null) player.onRowTap(items, index, openPlayer = onOpenRecording) else onOpenRecording(recording.id)
        },
        onClickLabel = if (player != null) rowTapLabel(isCurrent) else null,
        position = position,
        onAuthorClick = onOpenProfile,
        isCurrent = isCurrent,
        menuItems = recordingMenuItems(
            recording,
            onOpenRecording,
            onEnqueue = player?.let { p -> p::enqueue },
            onAddToPlaylist = onAddToPlaylist,
            onOpenProfile = onOpenProfile,
        ),
        isFirst = index == 0,
        isLast = index == items.lastIndex,
    )
}

/** Okładka 48 dp; bieżący utwór — obwódka w kolorze akcentu i ikona Play na przyciemnieniu (bez akcji). */
@Composable
internal fun RowCover(recordingId: String, isCurrent: Boolean) {
    val shape = MaterialTheme.shapes.small
    Box(
        Modifier
            .size(CoverSize)
            .clip(shape)
            .then(if (isCurrent) Modifier.border(2.dp, MaterialTheme.colorScheme.tertiary, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Cover(recordingId, Modifier.matchParentSize())
        if (isCurrent) {
            Box(Modifier.matchParentSize().background(Ink950.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                Icon(WatIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Nazwa autora; z [onAuthorClick] — klikalna („Profil: {nazwa}” dla TalkBack), niezależnie od wiersza. */
@Composable
private fun AuthorName(recording: Recording, onAuthorClick: ((String) -> Unit)?, modifier: Modifier = Modifier) {
    val clickable = onAuthorClick != null && recording.ownerId.isNotEmpty()
    val label = "Profil: ${recording.authorName}"
    Text(
        recording.authorName,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        // Web: UserLink text-ink-700 / dark:text-ink-300.
        color = MaterialTheme.colorScheme.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (clickable) {
            modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClickLabel = label, role = Role.Button) { onAuthorClick?.invoke(recording.ownerId) }
                .semantics { contentDescription = label }
                .padding(vertical = 4.dp, horizontal = 2.dp)
        } else {
            modifier.padding(vertical = 4.dp)
        },
    )
}

/** „★ 4,3 · 12 ocen” albo „Brak ocen” — średnia nigdy bez liczby ocen. */
@Composable
internal fun RatingBadge(recording: Recording) {
    val average = recording.ratingAverage
    val style = MaterialTheme.typography.bodySmall
    val colors = MaterialTheme.colorScheme
    if (average == null || recording.ratingCount == 0) {
        Text("Brak ocen", style = style, color = colors.onSurfaceVariant)
    } else {
        val avg = formatAverage(average)
        val count = ratingsLabel(recording.ratingCount)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = colors.primary)) { append("★ ") }
                withStyle(SpanStyle(color = colors.onSurface, fontWeight = FontWeight.SemiBold)) { append(avg) }
                append(" · $count")
            },
            style = style,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            // Dla TalkBack bez „gwiazdki” i kropki.
            modifier = Modifier.clearAndSetSemantics { contentDescription = "Średnia ocena $avg z 5, $count" },
        )
    }
}

/** Numer miejsca w rankingu: duży, krojem display; pierwsza trójka w kolorze akcentu. */
@Composable
private fun PositionNumber(position: Int) {
    val colors = MaterialTheme.colorScheme
    Text(
        "$position",
        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = TABULAR_NUMS),
        color = if (position <= 3) colors.tertiary else colors.onSurfaceVariant,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier
            .widthIn(min = 32.dp)
            .clearAndSetSemantics { contentDescription = "Miejsce $position" },
    )
}

/** Doładowanie kolejnej strony, gdy użytkownik przewinie blisko końca listy. */
@Composable
internal fun LoadMoreEffect(listState: LazyListState, state: RecordingsUiState, onLoadMore: () -> Unit) {
    val current by rememberUpdatedState(state)
    val loadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            // Liczba elementów w kluczu — po doklejeniu strony warunek sprawdzany jest ponownie.
            (lastVisible >= info.totalItemsCount - 1 - LOAD_MORE_THRESHOLD) to info.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (nearEnd, _) ->
                // Po błędzie doładowania nie ponawiamy automatycznie — od tego jest przycisk.
                if (nearEnd && current.loadMoreError == null) loadMore()
            }
    }
}

/** Stopka listy: wskaźnik doładowania albo błąd z przyciskiem ponowienia. */
@Composable
internal fun ListFooter(state: RecordingsUiState, onRetry: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        when {
            state.isLoadingMore -> CircularProgressIndicator()
            state.loadMoreError != null -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ErrorMessage(state.loadMoreError)
                SecondaryButton(onClick = onRetry) { Text("Spróbuj ponownie") }
            }
        }
    }
}

/**
 * Komunikat jednorazowy ([flash], np. po usunięciu nagrania): Snackbar w [host], potem [onFlashShown].
 * Snackbar działa w zakresie ekranu, więc wyczyszczenie klucza go nie przerywa.
 */
@Composable
internal fun FlashSnackbarEffect(host: SnackbarHostState, flash: String?, onFlashShown: () -> Unit) {
    val scope = rememberCoroutineScope()
    val shown by rememberUpdatedState(onFlashShown)
    LaunchedEffect(flash) {
        if (flash != null) {
            scope.launch { host.showSnackbar(flash) }
            shown()
        }
    }
}

// --- Podglądy (id okładek z tabeli CV w docs/mobile-spec.md) ---

private val previewRecordings = listOf(
    Recording(
        id = "00000000-0000-0000-0000-000000000000", title = "Nocne studio", authorName = "Ala Kowalska",
        durationSeconds = 214.0, sizeBytes = 5_200_000, createdAtMillis = 1_764_000_000_000,
        ratingAverage = 4.6, ratingCount = 12, ownerId = "u1",
    ),
    Recording(
        id = "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f", title = "Lampy VU — próba z bardzo długim tytułem nagrania",
        authorName = "Jan", durationSeconds = 3725.0, sizeBytes = 80_000_000, createdAtMillis = 1_763_900_000_000,
        ratingAverage = 4.2, ratingCount = 5, ownerId = "u2", visibility = Visibility.Unlisted,
    ),
    Recording(
        id = "d8e1f0a2-5c6b-4f7e-8a9d-0b1c2d3e4f50", title = "Szum taśmy", authorName = "Zażółć Gęślą",
        durationSeconds = 59.0, sizeBytes = 900_000, createdAtMillis = 1_763_800_000_000,
        ratingAverage = 3.9, ratingCount = 21, ownerId = "u3",
    ),
    Recording(
        id = "r1", title = "Demo", authorName = "Ola", durationSeconds = 128.0, sizeBytes = 2_000_000,
        createdAtMillis = 1_763_700_000_000, ownerId = "u4",
    ),
)

/**
 * Lista podglądowa (także zrzuty ekranu): menu „⋮” jak u zalogowanego z odtwarzaczem. [currentIndex] — wiersz
 * wyróżniony jako bieżący utwór (null — żaden).
 */
@Composable
internal fun RecordingListPreviewContent(ranked: Boolean, currentIndex: Int? = null) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(16.dp)) {
            previewRecordings.forEachIndexed { i, r ->
                val isCurrent = i == currentIndex
                RecordingListItem(
                    r,
                    onClick = {},
                    onClickLabel = rowTapLabel(isCurrent),
                    position = if (ranked) i + 1 else null,
                    onAuthorClick = {},
                    isCurrent = isCurrent,
                    menuItems = recordingMenuItems(r, {}, onEnqueue = {}, onAddToPlaylist = {}, onOpenProfile = {}),
                    isFirst = i == 0,
                    isLast = i == previewRecordings.lastIndex,
                )
            }
        }
    }
}

@Preview(name = "Lista — jasny", widthDp = 360)
@Composable
private fun RecordingListLightPreview() {
    WatifyTheme(ThemeChoice.Light) { RecordingListPreviewContent(ranked = false) }
}

@Preview(name = "Lista — ciemny", widthDp = 360)
@Composable
private fun RecordingListDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { RecordingListPreviewContent(ranked = false) }
}

@Preview(name = "Bieżący — jasny", widthDp = 360)
@Composable
private fun RecordingListCurrentLightPreview() {
    WatifyTheme(ThemeChoice.Light) { RecordingListPreviewContent(ranked = false, currentIndex = 1) }
}

@Preview(name = "Bieżący — ciemny", widthDp = 360)
@Composable
private fun RecordingListCurrentDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { RecordingListPreviewContent(ranked = false, currentIndex = 1) }
}

@Preview(name = "Ranking — jasny", widthDp = 360)
@Composable
private fun RankingLightPreview() {
    WatifyTheme(ThemeChoice.Light) { RecordingListPreviewContent(ranked = true, currentIndex = 0) }
}

@Preview(name = "Ranking — ciemny", widthDp = 360)
@Composable
private fun RankingDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { RecordingListPreviewContent(ranked = true, currentIndex = 0) }
}
