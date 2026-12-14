package app.watify.ui.playlists

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.Surface
import androidx.compose.foundation.BorderStroke
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.common.Cover
import app.watify.ui.common.WatCard
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.LinkButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.recordings.Visibility
import app.watify.ui.common.DELETED_RECORDING_ENTRY
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PlaylistBadge
import app.watify.ui.common.formatDate
import app.watify.ui.common.formatDuration
import app.watify.ui.common.playlistCountLabel
import app.watify.ui.menu.BackButton
import app.watify.ui.common.WatIcons
import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.currentRecordingId
import app.watify.data.recordings.Recording
import app.watify.ui.recordings.RowCover
import app.watify.ui.recordings.RowMenuItem
import app.watify.ui.recordings.RowMoreMenu
import app.watify.ui.recordings.recordingMenuItems
import app.watify.ui.recordings.rowCustomActions
import app.watify.ui.recordings.rowTapLabel

/**
 * Ekran playlisty z panelem „Dodaj nagrania” (gdy `canEdit && isAddingRecordings`). Efekty
 * (`PlaylistEffect.Deleted`, `AddRecordingsEffect.Added`) zbiera WatifyNavHost.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(
    viewModel: PlaylistViewModel,
    addRecordingsViewModel: AddRecordingsViewModel,
    onOpenRecording: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onBack: () -> Unit,
    /**
     * „Odtwórz” w nagłówku (U5), dotknięcie wpisu gra od niego (RT5–RT6), „Dodaj do kolejki” w menu wpisu;
     * null — bez odtwarzacza (podgląd).
     */
    player: PlayerViewModel? = null,
    /** „Dodaj do playlisty” w menu wpisu (arkusz wyboru playlisty); null — gość, bez pozycji. */
    onAddToPlaylist: ((recordingId: String) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val playlist = state.playlist

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (state.notFound) "Playlista" else playlist?.name ?: "Playlista",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when {
            state.notFound -> CenteredMessage("Nie ma takiej playlisty.", "Wróć", onBack, modifier)
            playlist == null && state.error != null -> ErrorScreen(state.error!!, onRetry = viewModel::retry, modifier = modifier)
            playlist == null -> LoadingBox(modifier)
            else -> PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = modifier,
            ) {
                PlaylistContent(state, playlist, viewModel, addRecordingsViewModel, onOpenRecording, onOpenProfile, player, onAddToPlaylist)
            }
        }
    }

    if (state.confirmDelete && playlist != null) {
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Usunąć playlistę?") },
            text = { Text("Playlista „${playlist.name}” zostanie trwale usunięta. Nagrania w niej zostaną.") },
            confirmButton = {
                LinkButton(
                    onClick = viewModel::confirmDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(if (state.isDeleting) "Usuwanie…" else "Usuń") }
            },
            dismissButton = { LinkButton(onClick = viewModel::cancelDelete) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun PlaylistContent(
    state: PlaylistUiState,
    playlist: Playlist,
    viewModel: PlaylistViewModel,
    addRecordingsViewModel: AddRecordingsViewModel,
    onOpenRecording: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    player: PlayerViewModel?,
    onAddToPlaylist: ((String) -> Unit)?,
) {
    val addState by addRecordingsViewModel.uiState.collectAsStateWithLifecycle()
    val currentId = currentRecordingId(player)
    val panelOpen = state.canEdit && state.isAddingRecordings
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header") {
            PlaylistHeader(playlist, onOpenProfile, onPlay = player?.let { p -> { p.playPlaylist(playlist) } })
        }
        item(key = "manage") {
            if (state.isEditing) {
                EditForm(state, viewModel)
            } else {
                ManageActions(state, panelOpen, viewModel)
            }
        }
        if (panelOpen) {
            addRecordingsPanel(addState, addRecordingsViewModel, onClose = viewModel::closeAddRecordings, onOpenProfile)
        }
        state.itemsError?.let { error -> item(key = "itemsError") { ErrorMessage(error) } }
        if (playlist.items.isEmpty()) {
            item(key = "empty") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Ta playlista jest pusta.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.canEdit && !panelOpen) {
                        Button(onClick = viewModel::openAddRecordings) { Text("Dodaj nagrania") }
                    }
                }
            }
        } else {
            itemsIndexed(playlist.items, key = { _, entry -> "entry-${entry.id}" }) { index, entry ->
                val isCurrent = entry.recording != null && entry.recording.id == currentId
                EntryRow(
                    position = index + 1,
                    entry = entry,
                    isFirst = index == 0,
                    isLast = index == playlist.items.lastIndex,
                    canEdit = state.canEdit,
                    busy = state.isBusy,
                    viewModel = viewModel,
                    onTap = {
                        if (player != null) {
                            player.onPlaylistEntryTap(playlist, index, openPlayer = onOpenRecording)
                        } else {
                            entry.recording?.let { onOpenRecording(it.id) }
                        }
                    },
                    onClickLabel = if (player != null) rowTapLabel(isCurrent) else null,
                    onOpenRecording = onOpenRecording,
                    onOpenProfile = onOpenProfile,
                    isCurrent = isCurrent,
                    onEnqueue = player?.let { p -> p::enqueue },
                    onAddToPlaylist = onAddToPlaylist,
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PlaylistHeader(playlist: Playlist, onOpenProfile: (String) -> Unit, onPlay: (() -> Unit)? = null) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                playlist.name,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading() },
            )
            if (playlist.visibility == Visibility.Unlisted) PlaylistBadge()
        }
        AuthorLink("Autor: ${playlist.ownerName}", playlist.ownerName, playlist.ownerId, onOpenProfile)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Utworzona ${formatDate(playlist.createdAtMillis)}", style = MaterialTheme.typography.bodySmall, color = muted)
            Text(playlistCountLabel(playlist.itemCount), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        playlist.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (playlist.visibility == Visibility.Unlisted) {
            Text(
                "Playlista niepubliczna — dostępna tylko przez link, nie ma jej na profilu autora.",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
        // U5: „Odtwórz” — od pierwszego wpisu z nagraniem (PQ1); bez nagrań przycisku nie ma.
        if (onPlay != null && playlist.items.any { it.recording != null }) {
            Button(onClick = onPlay, modifier = Modifier.padding(top = 8.dp)) {
                Icon(WatIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Odtwórz", Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** Klikalna nazwa autora → profil („Profil: {nazwa}” dla TalkBack). */
@Composable
internal fun AuthorLink(text: String, name: String, userId: String, onOpenProfile: (String) -> Unit) {
    val label = "Profil: $name"
    val clickable = userId.isNotEmpty()
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = if (clickable) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (clickable) {
            Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClickLabel = label, role = Role.Button) { onOpenProfile(userId) }
                .semantics { contentDescription = label }
                .padding(vertical = 4.dp, horizontal = 2.dp)
        } else {
            Modifier
        },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ManageActions(state: PlaylistUiState, panelOpen: Boolean, viewModel: PlaylistViewModel) {
    if (!state.canEdit && !state.canDelete && state.deleteError == null) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (state.canEdit && !panelOpen) {
                Button(onClick = viewModel::openAddRecordings, enabled = !state.isDeleting) { Text("Dodaj nagrania") }
            }
            if (state.canEdit) {
                SecondaryButton(onClick = viewModel::startEdit, enabled = !state.isDeleting) { Text("Edytuj") }
            }
            if (state.canDelete) {
                SecondaryButton(
                    onClick = viewModel::requestDelete,
                    enabled = !state.isDeleting,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(if (state.isDeleting) "Usuwanie…" else "Usuń playlistę") }
            }
        }
        state.deleteError?.let { ErrorMessage(it) }
    }
}

@Composable
private fun EditForm(state: PlaylistUiState, viewModel: PlaylistViewModel) {
    WatCard(contentPadding = PaddingValues(16.dp)) {
        Column(Modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PlaylistFormFields(
                name = state.nameDraft,
                onNameChange = viewModel::onNameChange,
                nameError = state.nameError,
                description = state.descriptionDraft,
                onDescriptionChange = viewModel::onDescriptionChange,
                descriptionError = state.descriptionError,
                visibility = state.visibilityDraft,
                onVisibilityChange = viewModel::onVisibilityChange,
                enabled = !state.isSaving,
            )
            state.saveError?.let { ErrorMessage(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = viewModel::save, enabled = !state.isSaving) {
                    Text(if (state.isSaving) "Zapisywanie…" else "Zapisz")
                }
                SecondaryButton(onClick = viewModel::cancelEdit, enabled = !state.isSaving) { Text("Anuluj") }
            }
        }
    }
}

/**
 * Wpis playlisty: numer, okładka, tytuł, autor, czas. Dotknięcie wpisu z nagraniem → [onTap] (z odtwarzaczem: RT5–RT6
 * — gra od tego wpisu albo otwiera odtwarzacz; [onClickLabel] dla TalkBack). Wpis po usuniętym nagraniu —
 * wyszarzony, nieklikalny. Menu „⋮”: akcje nagrania (Otwórz nagranie, Dodaj do kolejki, Dodaj do playlisty,
 * Profil twórcy), a u właściciela pod linią „W górę” / „W dół” / „Usuń z playlisty” (niedostępne teraz —
 * wyszarzone). Te same pozycje (tylko dostępne) jako akcje dostępności wiersza.
 */
@Composable
private fun EntryRow(
    position: Int,
    entry: PlaylistEntry,
    isFirst: Boolean,
    isLast: Boolean,
    canEdit: Boolean,
    busy: Boolean,
    viewModel: PlaylistViewModel,
    onTap: () -> Unit,
    onClickLabel: String?,
    onOpenRecording: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    isCurrent: Boolean,
    onEnqueue: ((Recording) -> Unit)?,
    onAddToPlaylist: ((String) -> Unit)?,
) {
    val recording = entry.recording
    val title = recording?.title ?: DELETED_RECORDING_ENTRY
    val recordingItems = if (recording != null) {
        recordingMenuItems(recording, onOpenRecording, onEnqueue, onAddToPlaylist, onOpenProfile)
    } else {
        emptyList()
    }
    val menuItems = if (canEdit) {
        recordingItems + listOf(
            RowMenuItem(
                "W górę",
                Icons.Filled.KeyboardArrowUp,
                enabled = !busy && !isFirst,
                dividerBefore = recordingItems.isNotEmpty(),
            ) { viewModel.moveUp(entry.id) },
            RowMenuItem("W dół", Icons.Filled.KeyboardArrowDown, enabled = !busy && !isLast) {
                viewModel.moveDown(entry.id)
            },
            RowMenuItem("Usuń z playlisty", Icons.Filled.Close, enabled = !busy) { viewModel.removeItem(entry.id) },
        )
    } else {
        recordingItems
    }
    val rowModifier = if (recording != null) {
        Modifier.clickable(onClickLabel = onClickLabel, onClick = onTap)
    } else {
        // Nieklikalny, ale jeden węzeł dla TalkBack (z akcjami właściciela).
        Modifier.semantics(mergeDescendants = true) {}
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (recording != null) {
            MaterialTheme.colorScheme.surface
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            rowModifier
                .fillMaxWidth()
                .rowCustomActions(menuItems)
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "$position.",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_NUMS),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 24.dp),
            )
            // Okładka 48 dp (bieżący — znacznik jak na listach); usunięte nagranie — puste pole.
            if (recording != null) {
                RowCover(recording.id, isCurrent)
            } else {
                Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant))
            }
            Column(Modifier.weight(1f)) {
                if (recording == null) {
                    Text(
                        DELETED_RECORDING_ENTRY,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        recording.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCurrent) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f, fill = false)) {
                            AuthorLink(recording.authorName, recording.authorName, recording.ownerId, onOpenProfile)
                        }
                        Text(
                            formatDuration(recording.durationSeconds),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            RowMoreMenu(title, menuItems)
        }
    }
}
