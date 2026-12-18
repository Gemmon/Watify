package app.watify.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.watify.data.playlists.PlaylistVisibility
import app.watify.ui.theme.thumbnail

private val SheetShape = RoundedCornerShape(
    topStart = CornerSize(100), topEnd = CornerSize(100), bottomEnd = CornerSize(0), bottomStart = CornerSize(0),
)

/**
 * A playlist's cover: the shape of a track's cover with two more sheets behind it, so a playlist is
 * told from a track at a glance (web/src/components/PlaylistCover.tsx, D-065). The API has no picture
 * of a playlist, so it is drawn from the playlist's id: also for an empty one, and whatever covers its
 * tracks have. Decoration, so TalkBack skips it.
 */
@Composable
fun PlaylistCover(playlistId: String, size: Dp, modifier: Modifier = Modifier) {
    val spec = remember(playlistId) { CoverSpec(playlistId) }
    Column(modifier.size(size)) {
        Sheet(spec.band, 0.72f, Modifier.weight(4f).align(Alignment.CenterHorizontally))
        Spacer(Modifier.weight(2f))
        Sheet(spec.base, 0.86f, Modifier.weight(4f).align(Alignment.CenterHorizontally))
        Spacer(Modifier.weight(2f))
        Cover(playlistId, Modifier.weight(88f).fillMaxWidth().clip(coverShape(size)))
    }
}

@Composable
private fun Sheet(color: Color, width: Float, modifier: Modifier) =
    Box(modifier.fillMaxWidth(width).background(color, SheetShape))

/** The corners of a cover by its size (docs/design/tokens.md). */
@Composable
fun coverShape(size: Dp): Shape = when {
    size <= 32.dp -> MaterialTheme.shapes.thumbnail
    size < 120.dp -> MaterialTheme.shapes.small
    else -> MaterialTheme.shapes.large
}

/** A lock for a private playlist, a link for one that opens by its link; nothing for a public one. */
@Composable
fun VisibilityIcon(
    visibility: PlaylistVisibility,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    tint: Color = LocalContentColor.current,
) {
    val icon = when (visibility) {
        PlaylistVisibility.Public -> return
        PlaylistVisibility.Unlisted -> WatIcons.Link
        PlaylistVisibility.Private -> WatIcons.Lock
    }
    Icon(icon, contentDescription = playlistVisibilityLabel(visibility), tint = tint, modifier = modifier.size(size))
}

// --- Previews ---

@Composable
internal fun PlaylistCoversPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(120.dp, 56.dp, 28.dp).forEach { size ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PREVIEW_COVER_SEEDS.drop(3).take(2).forEach { PlaylistCover(it, size) }
                }
            }
        }
    }
}
