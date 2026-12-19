package app.watify.ui.menu

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.watify.R
import app.watify.data.playlists.Playlist
import app.watify.ui.common.PagedState
import app.watify.ui.common.PlaylistCover
import app.watify.ui.common.VisibilityIcon

/** Playlists the drawer lists, as many as the web's side menu; the rest are in the library. */
const val MENU_PLAYLISTS = 8

/** How many are read, to count them: as the web does. */
const val MENU_PLAYLISTS_READ = 100

sealed interface MenuPlaylists {
    /** No playlists, a guest, or the first read is not done: the section is not there. */
    data object Hidden : MenuPlaylists

    /** They could not be read, and there are none from before. */
    data object Failed : MenuPlaylists

    /** The newest ones; [total] counts all of them. */
    data class Shown(val playlists: List<Playlist>, val total: Int) : MenuPlaylists
}

/** Rule M4 in docs/mobile/android-contract.md. Those a moderator removed are left out. */
fun menuPlaylists(list: PagedState<Playlist>): MenuPlaylists {
    val own = list.items.filterNot { it.isRemoved }
    return when {
        own.isNotEmpty() -> MenuPlaylists.Shown(own.take(MENU_PLAYLISTS), own.size)
        list.items.isEmpty() && list.error != null -> MenuPlaylists.Failed
        else -> MenuPlaylists.Hidden
    }
}

/** The section of the drawer with the newest playlists (D-089). */
@Composable
internal fun MenuPlaylistsSection(
    playlists: MenuPlaylists,
    onOpen: (String) -> Unit,
    onOpenAll: () -> Unit,
    onRetry: () -> Unit,
) {
    if (playlists is MenuPlaylists.Hidden) return
    val colors = MaterialTheme.colorScheme
    MenuDivider()
    Text(
        stringResource(R.string.playlist_playlists).uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(start = 28.dp, end = 28.dp, bottom = 4.dp).semantics { heading() },
    )
    when (playlists) {
        is MenuPlaylists.Shown -> {
            playlists.playlists.forEach { playlist ->
                MenuPlaylistRow(onClick = { onOpen(playlist.id) }) {
                    PlaylistCover(playlist.id, playlist.covers, 28.dp)
                    Text(
                        playlist.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    VisibilityIcon(playlist.visibility, tint = colors.onSurfaceVariant)
                }
            }
            if (playlists.total > playlists.playlists.size) {
                MenuPlaylistRow(onClick = onOpenAll) { SmallText(stringResource(R.string.menu_all_playlists, playlists.total)) }
            }
        }
        else -> MenuPlaylistRow(onClick = onRetry) {
            SmallText(stringResource(R.string.menu_playlists_failed), Modifier.weight(1f))
            Text(stringResource(R.string.common_retry), style = MaterialTheme.typography.labelLarge, color = colors.primary)
        }
    }
}

@Composable
private fun SmallText(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier,
)

/** 48 dp high, in line with the other entries of the drawer. */
@Composable
private fun MenuPlaylistRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}
