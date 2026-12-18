package app.watify.ui.common

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.watify.data.playlists.PlaylistVisibility

// Who may open a playlist (D-087), in the words the web uses too.

fun playlistVisibilityLabel(visibility: PlaylistVisibility): String = when (visibility) {
    PlaylistVisibility.Public -> "Public"
    PlaylistVisibility.Unlisted -> "Link only"
    PlaylistVisibility.Private -> PRIVATE_BADGE
}

fun playlistVisibilityHint(visibility: PlaylistVisibility): String = when (visibility) {
    PlaylistVisibility.Public -> "On your profile; anyone can open it."
    PlaylistVisibility.Unlisted -> "Not on your profile; anyone with the link can open it."
    PlaylistVisibility.Private -> "Only you can open it."
}

/** The three levels, each with what it means. */
@Composable
fun PlaylistVisibilityChooser(
    selected: PlaylistVisibility,
    onSelect: (PlaylistVisibility) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Who can open it", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        PlaylistVisibility.entries.forEach { option ->
            val isSelected = option == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .border(
                        1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        MaterialTheme.shapes.medium,
                    )
                    .selectable(
                        selected = isSelected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    )
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The whole row handles the tap: a bigger target and one node for TalkBack.
                RadioButton(selected = isSelected, onClick = null, enabled = enabled)
                Column(Modifier.padding(start = 8.dp)) {
                    Text(playlistVisibilityLabel(option))
                    Text(
                        playlistVisibilityHint(option),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
