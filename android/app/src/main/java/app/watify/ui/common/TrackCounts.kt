package app.watify.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.ui.theme.TABULAR_NUMS

@Composable
private fun playsText(plays: Int, compact: Boolean): String =
    pluralStringResource(R.plurals.track_plays, plays, formatCount(plays, compact))

@Composable
private fun likesText(likes: Int, compact: Boolean): String =
    pluralStringResource(R.plurals.track_likes, likes, formatCount(likes, compact))

/**
 * "1.2k plays · 34 likes" for a row of a list (D-084). Zero is shown as zero. TalkBack reads the full
 * numbers, not the shortened ones.
 */
@Composable
fun TrackCountsCompact(plays: Int, likes: Int, modifier: Modifier = Modifier) {
    val spoken = stringResource(R.string.track_counts_description, playsText(plays, false), likesText(likes, false))
    Text(
        stringResource(R.string.track_counts_summary, playsText(plays, true), likesText(likes, true)),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_NUMS),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = modifier.padding(vertical = 4.dp).clearAndSetSemantics { contentDescription = spoken },
    )
}

/**
 * The counts of the track screen, in full. A tap on the plays says they are counted once a day, as the
 * disclosure on the web does; the likes are a live region, so TalkBack announces a change.
 */
@Composable
fun TrackCountsFull(plays: Int, likes: Int, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    var explained by remember { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                playsText(plays, false),
                style = style.copy(fontFeatureSettings = TABULAR_NUMS),
                color = color,
                modifier = Modifier
                    .clickable(onClickLabel = stringResource(R.string.track_counts_once_a_day), role = Role.Button) { explained = !explained }
                    .padding(vertical = 4.dp),
            )
            Text("·", style = style, color = color, modifier = Modifier.padding(vertical = 4.dp).clearAndSetSemantics {})
            Text(
                likesText(likes, false),
                style = style.copy(fontFeatureSettings = TABULAR_NUMS),
                color = color,
                modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (explained) Text(stringResource(R.string.track_counts_once_a_day), style = MaterialTheme.typography.bodySmall, color = color)
    }
}
