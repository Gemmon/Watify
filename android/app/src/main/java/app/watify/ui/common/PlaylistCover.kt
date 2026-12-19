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
import app.watify.data.playlists.PlaylistCoverTrack
import app.watify.data.playlists.PlaylistVisibility
import app.watify.ui.theme.thumbnail

private val SheetShape = RoundedCornerShape(
    topStart = CornerSize(100), topEnd = CornerSize(100), bottomEnd = CornerSize(0), bottomStart = CornerSize(0),
)

/**
 * A playlist's cover: the shape of a track's cover with two more sheets behind it, so a playlist is
 * told from a track at a glance (web/src/components/PlaylistCover.tsx, D-065). The sheets are the
 * covers of its first three tracks, the first in front and a strip of the others behind it (D-097);
 * sheets without a track are drawn from the playlist's id. Decoration, so TalkBack skips it.
 */
@Composable
fun PlaylistCover(playlistId: String, covers: List<PlaylistCoverTrack>, size: Dp, modifier: Modifier = Modifier) {
    val spec = remember(playlistId) { CoverSpec(playlistId) }
    val front = covers.getOrNull(0)
    Column(modifier.size(size)) {
        Sheet(covers.getOrNull(2), spec.band, 0.72f, Modifier.weight(4f).align(Alignment.CenterHorizontally))
        Spacer(Modifier.weight(2f))
        Sheet(covers.getOrNull(1), spec.base, 0.86f, Modifier.weight(4f).align(Alignment.CenterHorizontally))
        Spacer(Modifier.weight(2f))
        val shape = Modifier.weight(88f).fillMaxWidth().clip(coverShape(size))
        if (front == null) {
            Cover(playlistId, shape)
        } else {
            val isLarge = size >= 120.dp
            TrackCover(front.trackId, if (isLarge) front.largeUrl else front.smallUrl, shape, isLarge, front.version)
        }
    }
}

/** The strip of a sheet behind the front one: the middle of its track's cover. */
@Composable
private fun Sheet(track: PlaylistCoverTrack?, color: Color, width: Float, modifier: Modifier) {
    val strip = modifier.fillMaxWidth(width).clip(SheetShape)
    if (track == null) {
        Box(strip.background(color))
    } else {
        TrackCover(track.trackId, track.smallUrl, strip, version = track.version)
    }
}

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
                    PREVIEW_COVER_SEEDS.drop(3).take(2).forEach { PlaylistCover(it, emptyList(), size) }
                }
                // With three tracks, and with one.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(3, 1).forEach { count ->
                        PlaylistCover(PREVIEW_COVER_SEEDS[0], PREVIEW_COVER_SEEDS.take(count).map { PlaylistCoverTrack(it) }, size)
                    }
                }
            }
        }
    }
}
