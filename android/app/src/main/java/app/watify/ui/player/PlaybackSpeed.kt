package app.watify.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.error.TextResource
import app.watify.core.settings.MAX_SPEED
import app.watify.core.settings.MIN_SPEED
import app.watify.core.settings.PlaybackSpeedStore
import app.watify.core.settings.clampSpeed
import app.watify.core.settings.formatSpeed
import app.watify.ui.common.formatBpm
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The playback speed for the player screen (D-085); the playback service applies what is set here. */
class PlaybackSpeedViewModel(private val store: PlaybackSpeedStore) : ViewModel() {
    val speed: StateFlow<Float> = store.speed

    init {
        // The service reads it too; reading it here shows the right speed before the first play.
        viewModelScope.launch { store.load() }
    }

    fun set(speed: Float) {
        viewModelScope.launch { store.set(speed) }
    }
}

/** The tempo heard at [speed]: the track's own BPM times the speed. */
fun bpmAtSpeed(bpm: Double, speed: Float): Double = bpm * speed

/** For the speed sheet: what the track's tempo becomes at [speed]. */
fun speedTempoLine(bpm: Double?, speed: Float): TextResource = when {
    bpm == null -> TextResource(R.string.player_speed_no_tempo)
    speed == 1f -> TextResource(R.string.player_speed_as_recorded, formatBpm(bpm))
    else -> TextResource(R.string.player_speed_plays_at, formatBpm(bpm), formatBpm(bpmAtSpeed(bpm, speed)))
}

/** For the details: the recorded tempo, and at another speed than 1× the one heard. */
fun tempoDetail(bpm: Double, speed: Float): TextResource =
    if (speed == 1f) {
        TextResource(R.string.player_tempo_plain, formatBpm(bpm))
    } else {
        TextResource(R.string.player_tempo_at_speed, formatBpm(bpm), formatBpm(bpmAtSpeed(bpm, speed)), formatSpeed(speed))
    }

/** Slider steps between 0.5× and 2× at 0.01 (Compose counts the steps between the ends). */
private val SPEED_STEPS = ((MAX_SPEED - MIN_SPEED) * 100).roundToInt() - 1

/** A button with the speed that opens a sheet with a slider, 0.5× to 2×, and the tempo heard. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedButton(speed: Float, bpm: Double?, onSpeedChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val changed = speed != 1f
    val description = stringResource(R.string.player_playback_speed, formatSpeed(speed))
    TextButton(
        onClick = { open = true },
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 72.dp)
            .semantics { contentDescription = description },
    ) {
        Text(
            formatSpeed(speed),
            fontWeight = FontWeight.SemiBold,
            color = if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (open) {
        ModalBottomSheet(onDismissRequest = { open = false }) {
            SpeedSheetContent(speed, bpm, onSpeedChange)
        }
    }
}

@Composable
internal fun SpeedSheetContent(speed: Float, bpm: Double?, onSpeedChange: (Float) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val speedLabel = stringResource(R.string.player_speed)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                speedLabel,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Text(formatSpeed(speed), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = speed,
            onValueChange = { onSpeedChange(clampSpeed(it)) },
            valueRange = MIN_SPEED..MAX_SPEED,
            steps = SPEED_STEPS,
            modifier = Modifier.semantics {
                contentDescription = speedLabel
                stateDescription = formatSpeed(speed)
            },
        )
        Text(
            speedTempoLine(bpm, speed).let { stringResource(it.id, *it.arguments.toTypedArray()) },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { onSpeedChange(1f) }, enabled = speed != 1f) { Text(stringResource(R.string.player_speed_reset)) }
    }
}
