package app.watify.player.queue

import app.watify.data.recordings.Recording
import java.util.UUID

// Model kolejki — QM w docs/mobile-spec.md (port sekcji Q z docs/player-spec.md). Czyste funkcje, bez mutacji.

data class QueueTrack(
    /** Unikalny w obrębie kolejki (to samo nagranie może wystąpić kilka razy). */
    val uid: String,
    /** Id nagrania. */
    val id: String,
    val title: String,
    val ownerId: String,
    val ownerName: String,
    val durationSeconds: Double? = null,
)

/** [index] = -1 ⇔ brak bieżącego. */
data class QueueState(val items: List<QueueTrack>, val index: Int)

sealed interface QueueSource {
    data class Playlist(val id: String) : QueueSource
}

val EMPTY_QUEUE: QueueState = QueueState(emptyList(), -1)

const val RESTART_THRESHOLD_MS: Long = 3_000

fun newUid(): String = UUID.randomUUID().toString()

/** Czy [i] jest poprawnym indeksem listy o długości [size]. */
private fun inRange(i: Int, size: Int): Boolean = i in 0 until size

/** Indeks bieżącego utworu albo -1, gdy stan wskazuje poza kolejkę (Q16). */
private fun currentIndex(state: QueueState): Int = if (inRange(state.index, state.items.size)) state.index else -1

/** Nowa lista z [track] wstawionym na pozycję [at]. */
private fun insertAt(items: List<QueueTrack>, at: Int, track: QueueTrack): List<QueueTrack> =
    items.subList(0, at) + track + items.subList(at, items.size)

/** QM1 — utwór kolejki z nagrania; inne pola nagrania nie są przenoszone. */
fun trackFrom(recording: Recording, uid: String = newUid()): QueueTrack = QueueTrack(
    uid = uid,
    id = recording.id,
    title = recording.title,
    ownerId = recording.ownerId,
    ownerName = recording.authorName,
    durationSeconds = recording.durationSeconds,
)

/** QM2 — `items[index]` albo null, gdy indeks poza zakresem. */
fun current(state: QueueState): QueueTrack? {
    val i = currentIndex(state)
    return if (i == -1) null else state.items[i]
}

/** QM3 — zastępuje kolejkę; [start] przycinany do [0, size-1]. */
fun playList(tracks: List<QueueTrack>, start: Int): QueueState {
    if (tracks.isEmpty()) return EMPTY_QUEUE
    return QueueState(tracks.toList(), start.coerceIn(0, tracks.size - 1))
}

/** QM4 — to samo nagranie co bieżące → ten sam stan; inaczej wstawia za bieżącym i ustawia jako bieżący. */
fun playNow(state: QueueState, track: QueueTrack): QueueState {
    if (current(state)?.id == track.id) return state
    if (state.items.isEmpty()) return QueueState(listOf(track), 0)
    val at = currentIndex(state) + 1
    return QueueState(insertAt(state.items, at, track), at)
}

/** QM6 — dopisuje na koniec; bieżący bez zmian (pusta kolejka → -1). */
fun enqueue(state: QueueState, track: QueueTrack): QueueState =
    QueueState(state.items + track, currentIndex(state))

/** QM7 — ustawia bieżący na [i]; poza zakresem lub ten sam indeks → ten sam stan. */
fun jumpTo(state: QueueState, i: Int): QueueState {
    if (!inRange(i, state.items.size) || i == state.index) return state
    return QueueState(state.items, i)
}

/** QM8 — następny utwór; na ostatnim lub przy pustej kolejce → null; z -1 → 0. */
fun next(state: QueueState): QueueState? {
    val i = currentIndex(state) + 1
    return if (i < state.items.size) QueueState(state.items, i) else null
}

/** QM9 — poprzedni utwór, gdy index > 0; inaczej null. */
fun prev(state: QueueState): QueueState? {
    val i = currentIndex(state)
    return if (i > 0) QueueState(state.items, i - 1) else null
}

/** QM10 — „Poprzednie” cofa na początek, gdy minęło ponad [RESTART_THRESHOLD_MS]. */
fun shouldRestart(positionMs: Long): Boolean = positionMs > RESTART_THRESHOLD_MS

/** QM11 — jak [next]; null = koniec kolejki. */
fun afterEnded(state: QueueState): QueueState? = next(state)

/** QM12 — usuwa pozycję [i], zachowując bieżący; usunięcie bieżącego → bieżącym dawny następny
 *  (albo nowy ostatni). Poza zakresem → ten sam stan; pusta → [EMPTY_QUEUE]. */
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

/** QM13 — przenosi element z [from] na [to] (semantyka splice); bieżący pozostaje bieżący.
 *  Poza zakresem lub from == to → ten sam stan. */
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

/** QM14 */
fun clear(): QueueState = EMPTY_QUEUE

/** QM17 — dopisuje [tracks] na koniec w podanej kolejności; bieżący bez zmian (pusta kolejka → -1).
 *  Pusta lista [tracks] → ten sam stan. */
fun enqueueAll(state: QueueState, tracks: List<QueueTrack>): QueueState {
    if (tracks.isEmpty()) return state
    return QueueState(state.items + tracks, currentIndex(state))
}

/** QM19' — usuwa utwory dodane ręcznie ([manual] — zbiór uid) tylko spośród nadchodzących (indeks > bieżący;
 *  bez bieżącego — wszystkie); bieżący i historia zostają, bieżący zostaje bieżący. Nic do usunięcia → ten sam stan;
 *  nic nie zostaje → [EMPTY_QUEUE]. */
fun clearManual(state: QueueState, manual: Set<String>): QueueState {
    val cur = currentIndex(state)
    val keep = { k: Int, t: QueueTrack -> k <= cur || t.uid !in manual }
    if (state.items.withIndex().all { (k, t) -> keep(k, t) }) return state
    val items = state.items.filterIndexed(keep)
    if (items.isEmpty()) return EMPTY_QUEUE
    // Usuwane są tylko pozycje za bieżącym, więc jego indeks się nie zmienia.
    return QueueState(items, cur)
}

/** QM21 — „Dodaj do kolejki”: wstawia za bieżącym i za ciągłym blokiem ręcznie dodanych tuż po nim
 *  (bez bieżącego — blok od początku kolejki); bieżący bez zmian. */
fun enqueueManual(state: QueueState, track: QueueTrack, manual: Set<String>): QueueState {
    if (state.items.isEmpty()) return QueueState(listOf(track), -1)
    val cur = currentIndex(state)
    var at = cur + 1
    while (at < state.items.size && state.items[at].uid in manual) at++
    return QueueState(insertAt(state.items, at, track), cur)
}

/** QM22: pominięcie bieżącego — usuwa go, bieżącym zostaje następny; null bez bieżącego albo następnego. */
fun skipCurrent(state: QueueState): QueueState? {
    val cur = currentIndex(state)
    if (cur == -1 || cur + 1 >= state.items.size) return null
    return QueueState(state.items.filterIndexed { k, _ -> k != cur }, cur)
}

/** QM23: skok z pominięciem — i > index ≥ 0: bieżący usunięty, wybrana pozycja na jego miejscu (przeskoczone zostają w nadchodzących); inaczej jak [jumpTo]. */
fun jumpSkipping(state: QueueState, i: Int): QueueState {
    val cur = currentIndex(state)
    if (cur == -1 || !inRange(i, state.items.size) || i <= cur) return jumpTo(state, i)
    // Pominięty bieżący znika; wybrana pozycja wchodzi na jego miejsce, przeskoczone zostają za nią (nadchodzące).
    val items = state.items.toMutableList()
    val target = items.removeAt(i)
    items[cur] = target
    return QueueState(items, cur)
}
