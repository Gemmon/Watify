package app.watify.ui.track

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.tracks.Change
import app.watify.data.tracks.Corrections
import app.watify.data.tracks.GenreInfo
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.TracksRepository
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ChoiceField
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.SecondaryButton
import app.watify.ui.common.WatCard
import app.watify.ui.common.formatBpm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OwnerUiState(
    val track: Track? = null,
    val genres: List<GenreInfo> = emptyList(),
    /** The correction form in the edit sheet, as typed. */
    val genre: String? = null,
    val style: String = "",
    val bpm: String = "",
    val bpmError: String? = null,
    val isBusy: Boolean = false,
    val error: String? = null,
) {
    /** The analysis has to be there to be corrected; the web offers it for the same states. */
    val canCorrect: Boolean
        get() = track?.status in setOf(TrackStatus.Ready, TrackStatus.Published, TrackStatus.HeldForReview)
}

/** The owner's side of a track: publishing it (U9) and correcting what the analysis found. */
class TrackOwnerViewModel(
    private val tracks: TracksRepository,
    private val translator: ErrorTranslator,
    private val onChanged: (Track) -> Unit,
) : ViewModel() {
    private val _uiState = MutableStateFlow(OwnerUiState())
    val uiState: StateFlow<OwnerUiState> = _uiState.asStateFlow()

    fun onTrack(track: Track) = _uiState.update { it.copy(track = track) }

    fun publish() = change { tracks.publish(it.id) }

    /** Fills the correction form with what is shown now. */
    fun startEdit() {
        val track = _uiState.value.track ?: return
        _uiState.update { it.filledFrom(track) }
        if (_uiState.value.genres.isEmpty()) {
            viewModelScope.launch {
                (tracks.genres() as? ApiResult.Success)?.let { r -> _uiState.update { it.copy(genres = r.value) } }
            }
        }
    }

    /** The sheet was closed: its message must not stay on the card. */
    fun cancelEdit() = _uiState.update { it.copy(bpmError = null, error = null) }

    /** A style belongs to its genre, so another genre drops it. */
    fun onGenreChange(genre: String?) = _uiState.update {
        it.copy(genre = genre, style = if (genre == it.genre) it.style else "", error = null)
    }

    fun onStyleChange(style: String) = _uiState.update { it.copy(style = style.take(MAX_STYLE), error = null) }
    fun onBpmChange(text: String) = _uiState.update { it.copy(bpm = text, bpmError = null, error = null) }

    fun save() {
        val s = _uiState.value
        val track = s.track ?: return
        val text = s.bpm.trim().replace(',', '.')
        val bpm = text.replace(java.text.DecimalFormatSymbols.getInstance().decimalSeparator, '.').toDoubleOrNull()
        if (text.isNotEmpty() && (bpm == null || bpm !in BPM_RANGE)) {
            _uiState.update { it.copy(bpmError = translator.string(R.string.track_invalid_tempo)) }
            return
        }
        val style = s.style.trim().ifEmpty { null }
        val corrections = Corrections(
            genre = Change(s.genre).takeIf { s.genre != track.genre },
            style = Change(style).takeIf { style != track.style },
            // Compared as shown: the analysis has more decimals than the field.
            bpm = Change(bpm).takeIf { text != track.bpm?.let(::bpmText).orEmpty() },
        )
        if (!corrections.isEmpty) change { tracks.correct(it.id, corrections) }
    }

    fun scaleBpm(double: Boolean) = change { tracks.scaleBpm(it.id, double) }

    /** Back to what the analysis found. */
    fun reset() = change { track ->
        when (val result = tracks.clearCorrections(track.id)) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> tracks.get(track.id)
        }
    }

    private fun change(action: suspend (Track) -> ApiResult<Track>) {
        val s = _uiState.value
        val track = s.track ?: return
        if (s.isBusy) return
        _uiState.update { it.copy(isBusy = true, error = null) }
        viewModelScope.launch {
            when (val result = action(track)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isBusy = false, track = result.value).filledFrom(result.value) }
                    onChanged(result.value)
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isBusy = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    companion object {
        val BPM_RANGE = 1.0..400.0
        const val MAX_STYLE = 60

        private fun OwnerUiState.filledFrom(track: Track) = copy(
            genre = track.genre,
            style = track.style.orEmpty(),
            bpm = track.bpm?.let(::bpmText).orEmpty(),
            bpmError = null,
            error = null,
        )

        private fun bpmText(bpm: Double): String = formatBpm(bpm).removeSuffix(" BPM")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackOwnerSection(viewModel: TrackOwnerViewModel, onCorrect: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val track = state.track ?: return
    val enabled = !state.isBusy
    WatCard(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.track_your_track), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (track.status == TrackStatus.Ready) {
                Text(stringResource(R.string.track_it_is_ready_nobody_else))
                ActionButton(onClick = viewModel::publish, enabled = enabled) { Text(stringResource(R.string.track_publish)) }
            }
            Text(
                listOfNotNull(track.genre, track.style, track.bpm?.let(::formatBpm)).joinToString(" · ")
                    .ifEmpty { stringResource(R.string.track_the_analysis_found_no_genre) },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.canCorrect) SecondaryButton(onClick = onCorrect, enabled = enabled) { Text(stringResource(R.string.track_correct)) }
                if (track.bpm != null) {
                    SecondaryButton(onClick = { viewModel.scaleBpm(double = false) }, enabled = enabled) { Text(stringResource(R.string.track_half_tempo)) }
                    SecondaryButton(onClick = { viewModel.scaleBpm(double = true) }, enabled = enabled) { Text(stringResource(R.string.track_double_tempo)) }
                }
                if (track.isCorrected) LinkButton(onClick = viewModel::reset, enabled = enabled) { Text(stringResource(R.string.track_undo_corrections)) }
            }
            state.error?.let { ErrorMessage(it) }
        }
    }
}

/**
 * Genre, style and BPM in the edit sheet, saved on their own as on the web (D-055). An emptied field
 * brings back what the analysis found.
 */
@Composable
internal fun CorrectionsForm(viewModel: TrackOwnerViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (!state.canCorrect) return
    val enabled = !state.isBusy
    val focusManager = LocalFocusManager.current
    val save = {
        focusManager.clearFocus()
        viewModel.save()
    }
    // A genre the list does not have still shows as the current one.
    val names = state.genres.map { it.name }
    val genres = listOfNotNull(state.genre?.takeIf { it !in names }) + names
    WatCard(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.track_corrections_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            ChoiceField(
                stringResource(R.string.browse_genre), state.genre, genres, viewModel::onGenreChange, enabled,
                emptyLabel = stringResource(R.string.track_corrections_not_set),
            )
            OutlinedTextField(
                value = state.style,
                onValueChange = viewModel::onStyleChange,
                label = { Text(stringResource(R.string.browse_style)) },
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.bpm,
                onValueChange = viewModel::onBpmChange,
                label = { Text(stringResource(R.string.track_tempo_bpm)) },
                singleLine = true,
                enabled = enabled,
                isError = state.bpmError != null,
                supportingText = state.bpmError?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth(),
            )
            state.error?.let { ErrorMessage(it) }
            ActionButton(onClick = save, enabled = enabled) {
                Text(stringResource(if (state.isBusy) R.string.common_saving else R.string.track_corrections_save))
            }
        }
    }
}
