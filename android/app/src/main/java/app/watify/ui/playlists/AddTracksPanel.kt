package app.watify.ui.playlists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.data.tracks.Track
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.PLAYLIST_MAX_TRACKS
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.TrackCover
import app.watify.ui.common.formatDuration
import app.watify.ui.search.TempoFilter
import app.watify.ui.search.rangeLabel
import app.watify.ui.theme.TABULAR_NUMS

/** The "Add tracks" panel as items of the playlist's own list: a search and one page of results. */
internal fun LazyListScope.addTracksPanel(
    state: AddTracksUiState,
    viewModel: AddTracksViewModel,
    onClose: () -> Unit,
    onOpenProfile: (String) -> Unit,
    musicPlaying: () -> Boolean,
) {
    item(key = "add-header") { PanelHeader(state, viewModel, onClose, musicPlaying) }
    when {
        // Earlier results stay until the new ones arrive: a shorter list would move the slider under the finger.
        state.isLoading && state.results.isEmpty() -> item(key = "add-loading") {
            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        state.error != null -> item(key = "add-error") {
            Column(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ErrorMessage(state.error)
                SecondaryButton(onClick = viewModel::retry) { Text(stringResource(R.string.common_retry)) }
            }
        }
        state.results.isEmpty() -> item(key = "add-empty") {
            Text(
                state.submittedTempo?.let { stringResource(R.string.playlist_nothing_found_in_tempo, rangeLabel(it)) }
                    ?: stringResource(R.string.playlist_nothing_found),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
        else -> items(state.results, key = { "add-${it.id}" }, contentType = { "result" }) { track ->
            ResultRow(track, state, onAdd = { viewModel.add(track) }, onOpenProfile = onOpenProfile)
        }
    }
    item(key = "add-end") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
}

@Composable
private fun PanelHeader(state: AddTracksUiState, viewModel: AddTracksViewModel, onClose: () -> Unit, musicPlaying: () -> Boolean) {
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(Modifier.padding(bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.playlist_add_tracks),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            SecondaryButton(onClick = onClose) { Text(stringResource(R.string.playlist_done)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = { Text(stringResource(R.string.playlist_search_for_tracks)) },
                placeholder = { Text(stringResource(R.string.playlist_title_tag_or_creator)) },
                singleLine = true,
                isError = state.queryError != null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.submit() }),
                modifier = Modifier.weight(1f),
            )
            ActionButton(onClick = viewModel::submit) { Text(stringResource(R.string.search_title)) }
        }
        state.queryError?.let { ErrorMessage(it) }
        TempoFilter(
            state.tempo, state.anyBpm, state.tick,
            onTempoChange = viewModel::onTempoChange,
            onAnyBpmChange = viewModel::onAnyBpmChange,
            onTickChange = viewModel::setTick,
            musicPlaying = musicPlaying,
        )
        if (state.isFull) ErrorMessage(stringResource(R.string.playlist_the_playlist_is_full_it, PLAYLIST_MAX_TRACKS))
        state.addError?.let { ErrorMessage(it) }
        val found = state.submittedQuery?.let { stringResource(R.string.playlist_search_results, it) } ?: stringResource(R.string.playlist_the_newest_tracks)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                listOfNotNull(found, state.submittedTempo?.let { rangeLabel(it) }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (state.isLoading && state.results.isNotEmpty()) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun ResultRow(
    track: Track,
    state: AddTracksUiState,
    onAdd: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val present = track.id in state.presentIds
    val adding = state.addingId == track.id
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TrackCover(
            track.id,
            track.coverSmallUrl,
            Modifier.size(40.dp).clip(MaterialTheme.shapes.small),
            version = track.coverVersion,
        )
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = false)) {
                    AuthorLink(track.authorName, track.authorName, track.ownerId, onOpenProfile)
                }
                Text(
                    track.durationSeconds?.let(::formatDuration).orEmpty(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val label = if (present) stringResource(R.string.playlist_add_again_description, track.title) else stringResource(R.string.playlist_add_description, track.title)
        SecondaryButton(
            onClick = onAdd,
            enabled = !state.isFull && state.addingId == null,
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Text(
                when {
                    adding -> stringResource(R.string.playlist_adding)
                    present -> stringResource(R.string.playlist_add_again)
                    else -> stringResource(R.string.playlist_add)
                },
            )
        }
    }
}
