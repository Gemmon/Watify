package app.watify.ui.track

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
    val isEditing: Boolean = false,
    val genre: String? = null,
    val style: String? = null,
    val bpm: String = "",
    val bpmError: String? = null,
    val isBusy: Boolean = false,
    val error: String? = null,
)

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

    fun startEdit() {
        val track = _uiState.value.track ?: return
        _uiState.update {
            it.copy(
                isEditing = true,
                genre = track.genre,
                style = track.style,
                bpm = track.bpm?.let(::bpmText).orEmpty(),
                bpmError = null,
                error = null,
            )
        }
        if (_uiState.value.genres.isEmpty()) {
            viewModelScope.launch {
                (tracks.genres() as? ApiResult.Success)?.let { r -> _uiState.update { it.copy(genres = r.value) } }
            }
        }
    }

    fun cancelEdit() = _uiState.update { it.copy(isEditing = false, error = null) }

    /** A style belongs to its genre, so another genre drops it. */
    fun onGenreChange(genre: String?) = _uiState.update {
        it.copy(genre = genre, style = it.style.takeIf { _ -> genre == it.genre }, error = null)
    }

    fun onStyleChange(style: String?) = _uiState.update { it.copy(style = style, error = null) }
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
        val corrections = Corrections(
            genre = Change(s.genre).takeIf { s.genre != track.genre },
            style = Change(s.style).takeIf { s.style != track.style },
            // Compared as shown: the analysis has more decimals than the field.
            bpm = Change(bpm).takeIf { text != track.bpm?.let(::bpmText).orEmpty() },
        )
        if (corrections.isEmpty) cancelEdit() else change { tracks.correct(it.id, corrections) }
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
                    _uiState.update { it.copy(isBusy = false, isEditing = false, track = result.value) }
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
        private fun bpmText(bpm: Double): String = formatBpm(bpm).removeSuffix(" BPM")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackOwnerSection(viewModel: TrackOwnerViewModel, modifier: Modifier = Modifier) {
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
            if (state.isEditing) {
                CorrectionsForm(state, viewModel)
            } else {
                Text(
                    listOfNotNull(track.genre, track.style, track.bpm?.let(::formatBpm)).joinToString(" · ")
                        .ifEmpty { stringResource(R.string.track_the_analysis_found_no_genre) },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(onClick = viewModel::startEdit, enabled = enabled) { Text(stringResource(R.string.track_correct)) }
                    if (track.bpm != null) {
                        SecondaryButton(onClick = { viewModel.scaleBpm(double = false) }, enabled = enabled) { Text(stringResource(R.string.track_half_tempo)) }
                        SecondaryButton(onClick = { viewModel.scaleBpm(double = true) }, enabled = enabled) { Text(stringResource(R.string.track_double_tempo)) }
                    }
                    if (track.isCorrected) LinkButton(onClick = viewModel::reset, enabled = enabled) { Text(stringResource(R.string.track_undo_corrections)) }
                }
            }
            state.error?.let { ErrorMessage(it) }
        }
    }
}

@Composable
private fun CorrectionsForm(state: OwnerUiState, viewModel: TrackOwnerViewModel) {
    val enabled = !state.isBusy
    ChoiceField(stringResource(R.string.browse_genre), state.genre, state.genres.map { it.name }, viewModel::onGenreChange, enabled)
    val styles = state.genres.firstOrNull { it.name == state.genre }?.styles.orEmpty()
    if (styles.isNotEmpty()) ChoiceField(stringResource(R.string.browse_style), state.style, styles, viewModel::onStyleChange, enabled)
    OutlinedTextField(
        value = state.bpm,
        onValueChange = viewModel::onBpmChange,
        label = { Text(stringResource(R.string.track_tempo_bpm)) },
        singleLine = true,
        enabled = enabled,
        isError = state.bpmError != null,
        supportingText = state.bpmError?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton(onClick = viewModel::save, enabled = enabled) { Text(if (state.isBusy) stringResource(R.string.common_saving) else stringResource(R.string.playlist_save)) }
        LinkButton(onClick = viewModel::cancelEdit, enabled = enabled) { Text(stringResource(R.string.common_cancel)) }
    }
}
