package app.watify.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// Parts of the player that several screens share.

const val ENQUEUED_MESSAGE = "Added to the queue"

/**
 * Shows a message of the player in the snackbar above the player bar; screens call it for example
 * after "Add to queue". Does nothing in previews.
 */
val LocalPlayerMessages = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * Id of the current track of the queue, for marking it in lists. Follows only the track and not the
 * position, so a list is not drawn again twice a second. null without a [player] (previews).
 */
@Composable
fun currentTrackId(player: PlayerViewModel?): String? {
    if (player == null) return null
    val flow = remember(player) { player.state.map { it.current?.id }.distinctUntilChanged() }
    val initial = remember(player) { player.state.value.current?.id }
    val id by flow.collectAsStateWithLifecycle(initialValue = initial)
    return id
}
