package app.watify.ui.search

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.ui.common.describe
import kotlin.math.roundToInt

/**
 * One slider that looks around a tempo, and "Any BPM" for no tempo filter (D-067). Search and a
 * playlist's "Add tracks" panel share it.
 * Moving the slider turns "Any BPM" off; turning that off by hand takes the tempo it rests on.
 * While the slider moves, it ticks quietly in the chosen tempo.
 */
@Composable
internal fun TempoFilter(
    /** Where the slider rests, also while [anyBpm] is on. */
    tempo: Int,
    anyBpm: Boolean,
    tick: Boolean,
    onTempoChange: (Int) -> Unit,
    onAnyBpmChange: (Boolean) -> Unit,
    onTickChange: (Boolean) -> Unit,
    musicPlaying: () -> Boolean,
) {
    val chosenTempo = tempo.takeUnless { anyBpm }
    val ticker = rememberTempoTicker(musicPlaying)
    val interaction = remember { MutableInteractionSource() }
    val dragged by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    LaunchedEffect(tick) { if (!tick) ticker.stop() }

    Column {
        Text(stringResource(R.string.search_tempo_label, tempoLabel(chosenTempo)), style = MaterialTheme.typography.labelLarge)
        // The line is there also without a tempo, so the slider does not jump under the finger
        // when its first move turns "Any BPM" off.
        Text(
            chosenTempo?.let { rangeLabel(it) } ?: stringResource(R.string.search_all_tempos),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = tempo.toFloat(),
                onValueChange = { value ->
                    val moved = value.roundToInt()
                    if (moved != tempo || anyBpm) onTempoChange(moved)
                    if (tick) ticker.tickAt(moved.coerceIn(BPM_DOMAIN), held = dragged || pressed)
                },
                onValueChangeFinished = ticker::letGo,
                valueRange = BPM_DOMAIN.first.toFloat()..BPM_DOMAIN.last.toFloat(),
                interactionSource = interaction,
                modifier = Modifier.weight(1f).describe(stringResource(R.string.browse_tempo)),
            )
            IconButton(onClick = { onTickChange(!tick) }) {
                Icon(
                    painterResource(if (tick) R.drawable.ic_volume else R.drawable.ic_muted),
                    contentDescription = if (tick) stringResource(R.string.search_turn_tempo_ticking_off) else stringResource(R.string.search_turn_tempo_ticking_on),
                )
            }
        }
        CheckRow(stringResource(R.string.search_any_bpm), anyBpm, onAnyBpmChange)
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label)
    }
}

@Composable
internal fun tempoLabel(tempo: Int?): String =
    if (tempo == null) stringResource(R.string.search_any_bpm)
    else stringResource(R.string.search_tempo_value, tempo, BPM_SPREAD)

/** The limits around a tempo in words. */
@Composable
internal fun rangeLabel(tempo: Int): String =
    stringResource(R.string.search_tempo_range, tempo - BPM_SPREAD, tempo + BPM_SPREAD)
