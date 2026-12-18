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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.data.playlists.PlaylistVisibility

// Who may open a playlist (D-087), in the words the web uses too.

@Composable
fun playlistVisibilityLabel(visibility: PlaylistVisibility): String = stringResource(
    when (visibility) {
        PlaylistVisibility.Public -> R.string.common_public
        PlaylistVisibility.Unlisted -> R.string.playlist_visibility_unlisted
        PlaylistVisibility.Private -> R.string.common_private
    },
)

@Composable
fun playlistVisibilityHint(visibility: PlaylistVisibility): String = stringResource(
    when (visibility) {
        PlaylistVisibility.Public -> R.string.playlist_visibility_public_hint
        PlaylistVisibility.Unlisted -> R.string.playlist_visibility_unlisted_hint
        PlaylistVisibility.Private -> R.string.playlist_visibility_private_hint
    },
)

/** The three levels, each with what it means. */
@Composable
fun PlaylistVisibilityChooser(
    selected: PlaylistVisibility,
    onSelect: (PlaylistVisibility) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.playlist_visibility_who_can_open), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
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
