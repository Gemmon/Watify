package app.watify.player.queue

import androidx.compose.foundation.layout.size
import app.watify.data.tracks.Track
import java.util.UUID

// The queue as pure functions that change nothing in place.

data class QueueTrack(
    /** Unique within the queue, where the same track may appear more than once. */
    val uid: String,
    /** Id of the track. */
    val id: String,
    val title: String,
    val ownerId: String,
    val ownerName: String,
    val durationSeconds: Double? = null,
    /** Where the listener found it, as in the listen events (E4). */
    val listenSource: String = ListenSource.TRACK,
)

/** Values of `source` in listen events (E4). */
object ListenSource {
    const val SEARCH = "search"
    const val PLAYLIST = "playlist"
    const val FEED = "feed"
    const val TRACK = "track"
    const val SIMILAR = "recs:more_like_this"
}

/** [index] is -1 when there is no current track. */
data class QueueState(val items: List<QueueTrack>, val index: Int)

sealed interface QueueSource {
    data class Playlist(val id: String) : QueueSource
}

val EMPTY_QUEUE: QueueState = QueueState(emptyList(), -1)

const val RESTART_THRESHOLD_MS: Long = 3_000

fun newUid(): String = UUID.randomUUID().toString()

/** Whether [i] is an index of a list of length [size]. */
private fun inRange(i: Int, size: Int): Boolean = i in 0 until size

/** Index of the current track, or -1 when the state points outside of the queue. */
private fun currentIndex(state: QueueState): Int = if (inRange(state.index, state.items.size)) state.index else -1

/** A new list with [track] at [at]. */
private fun insertAt(items: List<QueueTrack>, at: Int, track: QueueTrack): List<QueueTrack> =
    items.subList(0, at) + track + items.subList(at, items.size)

/** A queue entry of a track; its other fields are not carried over. */
fun trackFrom(
    track: Track,
    uid: String = newUid(),
    listenSource: String = ListenSource.TRACK,
): QueueTrack = QueueTrack(
    uid = uid,
    id = track.id,
    title = track.title,
    ownerId = track.ownerId,
    ownerName = track.authorName,
    durationSeconds = track.durationSeconds,
    listenSource = listenSource,
)

/** `items[index]`, or null when the index is out of range. */
fun current(state: QueueState): QueueTrack? {
    val i = currentIndex(state)
    return if (i == -1) null else state.items[i]
}

/** Replaces the queue; [start] is cut to [0, size-1]. */
fun playList(tracks: List<QueueTrack>, start: Int): QueueState {
    if (tracks.isEmpty()) return EMPTY_QUEUE
    return QueueState(tracks.toList(), start.coerceIn(0, tracks.size - 1))
}

/** Plays [track] right after the current one. For the same track the state stays as it is. */
fun playNow(state: QueueState, track: QueueTrack): QueueState {
    if (current(state)?.id == track.id) return state
    if (state.items.isEmpty()) return QueueState(listOf(track), 0)
    val at = currentIndex(state) + 1
    return QueueState(insertAt(state.items, at, track), at)
}

/** Adds to the end; the current track stays (an empty queue: -1). */
fun enqueue(state: QueueState, track: QueueTrack): QueueState =
    QueueState(state.items + track, currentIndex(state))

/** Makes [i] current; out of range or the same index leaves the state as it is. */
fun jumpTo(state: QueueState, i: Int): QueueState {
    if (!inRange(i, state.items.size) || i == state.index) return state
    return QueueState(state.items, i)
}

/** The next track; null at the last one or in an empty queue; from -1 to 0. */
fun next(state: QueueState): QueueState? {
    val i = currentIndex(state) + 1
    return if (i < state.items.size) QueueState(state.items, i) else null
}

/** The previous track while index > 0, else null. */
fun prev(state: QueueState): QueueState? {
    val i = currentIndex(state)
    return if (i > 0) QueueState(state.items, i - 1) else null
}

/** "Previous" goes to the start of the track once [RESTART_THRESHOLD_MS] have passed. */
fun shouldRestart(positionMs: Long): Boolean = positionMs > RESTART_THRESHOLD_MS

/** Like [next]; null is the end of the queue. */
fun afterEnded(state: QueueState): QueueState? = next(state)

/** Removes [i] and keeps the current track. When that is the one removed, the next one (or the new
 * last) becomes current. Out of range: the same state; nothing left: [EMPTY_QUEUE]. */
fun removeAt(state: QueueState, i: Int): QueueState {
    if (!inRange(i, state.items.size)) return state
    val items = state.items.filterIndexed { k, _ -> k != i }
    if (items.isEmpty()) return EMPTY_QUEUE
    val cur = currentIndex(state)
    return when {
        i < cur -> QueueState(items, cur - 1)
        i > cur -> QueueState(items, cur)
        else -> QueueState(items, minOf(cur, items.size - 1))
    }
}

/** Moves an entry from [from] to [to]; the current track stays current. Out of range or from == to:
 * the same state. */
fun moveItem(state: QueueState, from: Int, to: Int): QueueState {
    val n = state.items.size
    if (!inRange(from, n) || !inRange(to, n) || from == to) return state
    val items = state.items.toMutableList()
    val moved = items.removeAt(from)
    items.add(to, moved)
    val cur = currentIndex(state)
    val index = when {
        cur == -1 -> -1
        cur == from -> to
        from < cur && to >= cur -> cur - 1
        from > cur && to <= cur -> cur + 1
        else -> cur
    }
    return QueueState(items.toList(), index)
}

fun clear(): QueueState = EMPTY_QUEUE

/** Adds [tracks] to the end in their order; the current track stays (an empty queue: -1). Without
 * [tracks] the state stays as it is. */
fun enqueueAll(state: QueueState, tracks: List<QueueTrack>): QueueState {
    if (tracks.isEmpty()) return state
    return QueueState(state.items + tracks, currentIndex(state))
}

/** Removes the tracks the user added ([manual] holds their uids), but only upcoming ones (all of them
 * when nothing is current); the current track and the history stay. Nothing to remove: the same state;
 * nothing left: [EMPTY_QUEUE]. */
fun clearManual(state: QueueState, manual: Set<String>): QueueState {
    val cur = currentIndex(state)
    val keep = { k: Int, t: QueueTrack -> k <= cur || t.uid !in manual }
    if (state.items.withIndex().all { (k, t) -> keep(k, t) }) return state
    val items = state.items.filterIndexed(keep)
    if (items.isEmpty()) return EMPTY_QUEUE
    // Only entries after the current one go, so its index does not change.
    return QueueState(items, cur)
}

/** "Add to queue": puts the track after the current one and after the added tracks that directly follow
 * it (without a current track: that start the queue). The current track stays. */
fun enqueueManual(state: QueueState, track: QueueTrack, manual: Set<String>): QueueState {
    if (state.items.isEmpty()) return QueueState(listOf(track), -1)
    val cur = currentIndex(state)
    var at = cur + 1
    while (at < state.items.size && state.items[at].uid in manual) at++
    return QueueState(insertAt(state.items, at, track), cur)
}

/** Skips the current track: removes it and the next one becomes current; null without either. */
fun skipCurrent(state: QueueState): QueueState? {
    val cur = currentIndex(state)
    if (cur == -1 || cur + 1 >= state.items.size) return null
    return QueueState(state.items.filterIndexed { k, _ -> k != cur }, cur)
}

/** Jumps ahead and skips: the current track is removed and entry [i] takes its place; the ones jumped over stay upcoming. Otherwise like [jumpTo]. */
fun jumpSkipping(state: QueueState, i: Int): QueueState {
    val cur = currentIndex(state)
    if (cur == -1 || !inRange(i, state.items.size) || i <= cur) return jumpTo(state, i)
    // The skipped track goes, the chosen one takes its place and the ones jumped over follow it.
    val items = state.items.toMutableList()
    val target = items.removeAt(i)
    items[cur] = target
    return QueueState(items, cur)
}
