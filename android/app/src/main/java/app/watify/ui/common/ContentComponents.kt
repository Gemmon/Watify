package app.watify.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.data.tracks.Visibility

/** A short status in a pill, such as "Removed". */
@Composable
fun StatusBadge(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.secondary,
        shape = CircleShape,
        modifier = modifier,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** Public or private; [privateHint] shows under the choice while private is selected. */
@Composable
fun VisibilityChooser(
    selected: Visibility,
    onSelect: (Visibility) -> Unit,
    privateHint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.common_visibility), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        Visibility.entries.forEach { option ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = option == selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    )
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The whole row handles the tap: a bigger target and one node for TalkBack.
                RadioButton(selected = option == selected, onClick = null, enabled = enabled)
                Text(visibilityLabel(option), modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (selected == Visibility.Private) {
            Text(
                privateHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun tracksLabel(count: Int): String = pluralStringResource(R.plurals.common_track_count, count, count)

/** Public or private, in the words of the visibility chooser. */
@Composable
fun visibilityLabel(visibility: Visibility): String =
    stringResource(if (visibility == Visibility.Public) R.string.common_public else R.string.common_private)
