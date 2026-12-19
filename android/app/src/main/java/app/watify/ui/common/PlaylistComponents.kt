package app.watify.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.data.playlists.Playlist

/**
 * One playlist in a list: its cover, its title, and under it the number of tracks with a lock or a link
 * (D-087). The card is one target.
 */
@Composable
fun PlaylistListItem(playlist: Playlist, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        PlaylistSummary(playlist, 56.dp, Modifier.padding(12.dp))
    }
}

/** The cover, title and number of tracks of a playlist, for a row in a list or a sheet. */
@Composable
fun PlaylistSummary(playlist: Playlist, coverSize: Dp, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PlaylistCover(playlist.id, playlist.covers, coverSize)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    tracksLabel(playlist.trackCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    maxLines = 1,
                )
                VisibilityIcon(playlist.visibility, tint = muted)
                if (playlist.isRemoved) StatusBadge(stringResource(R.string.playlist_removed))
            }
        }
    }
}
