package app.watify.ui.tracks

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.watify.data.tracks.Track
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PagedState
import app.watify.ui.common.WatIcons
import app.watify.ui.player.CurrentTrack
import app.watify.ui.player.PlayerViewModel
import kotlinx.coroutines.flow.filter

/** Owners the user has just blocked: their tracks disappear from every list at once (C4). */
val LocalBlockedUsers = staticCompositionLocalOf<Set<String>> { emptySet() }

/** What the rows of a list of tracks can do. */
internal data class RowActions(
    val player: PlayerViewModel?,
    val onOpenTrack: (String) -> Unit,
    val onOpenProfile: (String) -> Unit,
    /** null for a guest. */
    val onAddToPlaylist: ((trackId: String) -> Unit)?,
)

/** [state] with the tracks of blocked creators taken out. */
@Composable
internal fun withoutBlocked(state: PagedState<Track>): PagedState<Track> {
    val blocked = LocalBlockedUsers.current
    return if (blocked.isEmpty()) state else state.copy(items = state.items.filter { it.ownerId !in blocked })
}

/** A list of tracks inside a bigger one, with its loading, error and empty states. */
internal fun LazyListScope.trackItems(
    state: PagedState<Track>,
    current: CurrentTrack?,
    actions: RowActions,
    emptyText: String,
    listenSource: String,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    /** false where every track is by the same creator. */
    showProfile: Boolean = true,
    /** For a list without a padding of its own. */
    horizontalPadding: Dp = 0.dp,
    emptyIcon: ImageVector = WatIcons.Music,
) {
    when {
        state.items.isEmpty() && state.isLoading -> item(key = "loading") {
            LoadingBox(Modifier.fillParentMaxWidth().padding(vertical = 32.dp))
        }
        state.items.isEmpty() && state.error != null -> item(key = "fullError") {
            ErrorScreen(state.error, onRetry = onRetry, modifier = Modifier.fillParentMaxWidth())
        }
        state.items.isEmpty() && state.endReached -> item(key = "empty") {
            CenteredMessage(emptyText, Modifier.fillParentMaxWidth(), icon = emptyIcon)
        }
        else -> {
            state.error?.let { error ->
                item(key = "error") { ErrorMessage(error, Modifier.padding(bottom = 8.dp)) }
            }
            itemsIndexed(state.items, key = { _, track -> track.id }, contentType = { _, _ -> "track" }) { index, _ ->
                Box(Modifier.padding(horizontal = horizontalPadding)) {
                    PlayableTrackRow(
                        state.items,
                        index,
                        player = actions.player,
                        current = current,
                        onOpenTrack = actions.onOpenTrack,
                        onOpenProfile = actions.onOpenProfile.takeIf { showProfile },
                        onAddToPlaylist = actions.onAddToPlaylist,
                        listenSource = listenSource,
                    )
                }
            }
            item(key = "footer") { ListFooter(state, onRetry = onLoadMore) }
        }
    }
}
