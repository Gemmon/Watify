package app.watify.player

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Close
import app.watify.R
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.error.ErrorTranslator
import app.watify.data.playlists.Playlist
import app.watify.data.tracks.TracksRepository
import app.watify.player.queue.EMPTY_QUEUE
import app.watify.player.queue.Persisted
import app.watify.player.queue.PlayerStateStore
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.player.queue.afterEnded
import app.watify.player.queue.clearManual as queueClearManual
import app.watify.player.queue.current as queueCurrent
import app.watify.player.queue.enqueueAll
import app.watify.player.queue.enqueueManual
import app.watify.player.queue.jumpSkipping as queueJumpSkipping
import app.watify.player.queue.moveItem
import app.watify.player.queue.next as queueNext
import app.watify.player.queue.playList as queuePlayList
import app.watify.player.queue.playNow as queuePlayNow
import app.watify.player.queue.prev as queuePrev
import app.watify.player.queue.removeAt as queueRemoveAt
import app.watify.player.queue.shouldRestart
import app.watify.player.queue.skipCurrent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okio.source

/**
 * The logic of the player, in the service: rules P in docs/mobile/android-contract.md. Knows nothing of
 * Android; every call, also from [low], comes on one thread (in the service the main one).
 */
class PlaybackEngine(
    private val low: LowLevelPlayer,
    private val tracks: TracksRepository,
    private val store: PlayerStateStore,
    private val translator: ErrorTranslator,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val listens: ListenTracker? = null,
    private val preloader: TrackPreloader? = null,
) : MusicPlayer {
    private val _state = MutableStateFlow(PlayerUiState())
    override val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var queue: QueueState = EMPTY_QUEUE
    /** Keeps the order of adding, as it is stored as a list. */
    private var manual: Set<String> = emptySet()
    private var source: QueueSource? = null
    private var notice: String? = null

    /** The position in the state: updated every 500 ms while playing, and at once by a seek. */
    private var positionMs: Long = 0
    /** Where the current track starts when its link is not loaded (restored, sought before play, a new link). */
    private var pendingPositionMs: Long = 0

    /** `uid` of the track whose link [low] has loaded; null for none. */
    private var loadedUid: String? = null
    /** Number of the current request for a link: answers to older ones are ignored. */
    private var requestSeq = 0
    private var linkPending = false
    /** The user wants music, so next, previous and removing go on playing. */
    private var wantPlay = false
    /** The end of the last track of the queue. */
    private var ended = false
    /** The last time a new link was asked for after an error. */
    private var refreshedUid: String? = null
    private var refreshedAt = 0L

    private var released = false
    /** A command came before [restore] ended, so the stored state must not replace the newer one. */
    private var touched = false

    private var tickJob: Job? = null
    private var saveJob: Job? = null

    private val listener = object : LowLevelPlayer.Listener {
        override fun onStateChanged() = handleStateChanged()
        override fun onEnded() = handleEnded()
        override fun onError() = handleError()
    }

    init {
        low.setListener(listener)
    }

    /** The playback speed (D-085), from the settings: [low] plays at it, listens count track time. */
    fun setSpeed(speed: Float) {
        if (released) return
        listens?.speedChanged(speed)
        low.setSpeed(speed)
    }

    // --- Life cycle ---

    /** Reads the state from [store], paused and without a link. */
    suspend fun restore() {
        val p = store.load()
        if (released || touched) return
        queue = p.queue
        manual = LinkedHashSet(p.manual)
        source = p.source
        val cur = queueCurrent(queue)
        pendingPositionMs = if (cur != null) p.positionMs.coerceAtLeast(0) else 0
        positionMs = pendingPositionMs
        publish()
    }

    /** Writes at once (a pause, onDestroy of the service). */
    suspend fun persistNow() {
        if (!released) refreshPosition()
        store.save(snapshot())
    }

    /** Detaches from [low] and ends the loops and waiting requests. */
    fun release() {
        if (released) return
        refreshPosition()
        listens?.end(ListenEnd.Close, positionMs)
        released = true
        requestSeq++
        low.setListener(null)
        tickJob?.cancel()
        tickJob = null
    }

    // --- MusicPlayer ---------------------------------------------------------------------------

    override fun playList(tracks: List<QueueTrack>, start: Int, source: QueueSource?) {
        if (!begin()) return
        this.source = source
        manual = emptySet()
        switchTo(queuePlayList(tracks, start), autoplay = true)
    }

    override fun playNow(track: QueueTrack) {
        if (!begin()) return
        val cur = queueCurrent(queue)
        if (cur != null && cur.id == track.id) {
            // The same track only goes on if it was not playing.
            if (!buildState().isActive) play()
            return
        }
        if (queue.items.isEmpty()) source = null
        manual = manual + track.uid
        if (cur != null && buildState().status != PlaybackStatus.Ended) {
            // Interrupting the current track skips it: it leaves the queue and the new one takes its place.
            manual = manual - cur.uid
            val items = queue.items.toMutableList()
            items[queue.index] = track
            switchTo(QueueState(items, queue.index), autoplay = true)
            return
        }
        // Without a current track, or after it ended by itself, that one stays in the history.
        switchTo(queuePlayNow(queue, track), autoplay = true)
    }

    override fun enqueue(track: QueueTrack) {
        if (!begin()) return
        // The place depends on what had been added before this track.
        queue = enqueueManual(queue, track, manual)
        manual = manual + track.uid
        changed()
    }

    override fun jumpTo(index: Int) {
        if (!begin()) return
        if (index !in queue.items.indices) return
        val cur = queueCurrent(queue)
        if (queue.items[index].uid == cur?.uid) {
            // The same index only goes on playing.
            play()
            return
        }
        // A jump ahead skips the current track: it leaves the queue and `manual`.
        if (cur != null && index > queue.index) manual = manual - cur.uid
        switchTo(queueJumpSkipping(queue, index), autoplay = true)
    }

    override fun next() {
        if (!begin()) return
        val cur = queueCurrent(queue)
        if (cur == null) {
            // Without a current track it starts from the first one and removes nothing.
            val following = queueNext(queue) ?: return
            switchTo(following, autoplay = wantsPlayback())
            return
        }
        // The skipped track leaves the queue and `manual`; at the last one nothing happens.
        val following = skipCurrent(queue) ?: return
        manual = manual - cur.uid
        switchTo(following, autoplay = wantsPlayback())
    }

    override fun previous() {
        if (!begin()) return
        if (queueCurrent(queue) == null) return
        if (shouldRestart(positionMs)) {
            seekTo(0)
            return
        }
        val previous = queuePrev(queue)
        if (previous != null) switchTo(previous, autoplay = wantsPlayback()) else seekTo(0)
    }

    override fun removeAt(index: Int) {
        if (!begin()) return
        val before = queue
        if (index !in before.items.indices) return
        val wasCurrent = index == before.index
        val after = queueRemoveAt(before, index)
        if (after === before) return
        manual = manual - before.items[index].uid
        if (wasCurrent) {
            switchTo(after, autoplay = wantsPlayback())
        } else {
            queue = after
            changed()
        }
    }

    override fun move(from: Int, to: Int) {
        if (!begin()) return
        val after = moveItem(queue, from, to)
        if (after === queue) return
        queue = after
        changed()
    }

    override fun clearManual() {
        if (!begin()) return
        // The history and the current track stay, with their "Added" mark.
        queue = queueClearManual(queue, manual)
        val remaining = queue.items.mapTo(HashSet()) { it.uid }
        manual = manual.filterTo(LinkedHashSet()) { it in remaining }
        changed()
    }

    override fun playlistItemsAdded(playlistId: String, tracks: List<QueueTrack>) {
        if (!begin()) return
        // Only for the playlist that plays; the playback does not change.
        if (source != QueueSource.Playlist(playlistId) || tracks.isEmpty()) return
        queue = enqueueAll(queue, tracks)
        changed()
    }

    override fun play() {
        if (!begin()) return
        val track = queueCurrent(queue)
        if (track == null) {
            // A queue without a current track starts from the first one.
            val first = queueNext(queue)
            if (first != null) switchTo(first, autoplay = true)
            return
        }
        if (linkPending) return
        if (loadedUid == track.uid) {
            wantPlay = true
            if (ended) {
                // After the end of the queue: from the start of the current track, whose link still works.
                ended = false
                positionMs = 0
                low.seekTo(0)
            }
            low.play()
            publish()
        } else {
            loadAndPlay(track)
        }
    }

    override fun pause() {
        if (!begin()) return
        stop()
    }

    override fun togglePlayPause() {
        if (!begin()) return
        if (buildState().isActive) pause() else play()
    }

    override fun seekTo(positionMs: Long) {
        if (!begin()) return
        val track = queueCurrent(queue) ?: return
        val target = positionMs.coerceAtLeast(0)
        ended = false
        if (loadedUid == track.uid) {
            low.seekTo(target)
        } else {
            // Without a loaded link this is where play will start.
            pendingPositionMs = target
        }
        this.positionMs = target
        publish()
        scheduleSave()
    }

    override fun dismissNotice() {
        if (!begin()) return
        notice = null
        publish()
    }

    // --- Inside ---

    /** false after [release]; otherwise notes that the state changed since the restore. */
    private fun begin(): Boolean {
        if (released) return false
        touched = true
        return true
    }

    private fun wantsPlayback(): Boolean = wantPlay || buildState().isActive

    /** Another current track: goes on playing if it played, else only switches (the link waits for play). */
    private fun switchTo(state: QueueState, autoplay: Boolean) {
        // A natural end has already closed the listen, then this does nothing.
        refreshPosition()
        listens?.end(if (queueCurrent(state) == null) ListenEnd.Stop else ListenEnd.Skip, positionMs)
        queue = state
        ended = false
        pendingPositionMs = 0
        positionMs = 0
        val track = queueCurrent(state)
        if (track == null) {
            stop(persist = false)
            unloadLink()
        } else if (autoplay) {
            loadAndPlay(track)
        } else {
            unloadLink()
        }
        changed()
    }

    /** Asks for a link and plays from [pendingPositionMs]. */
    private fun loadAndPlay(track: QueueTrack) {
        val seq = ++requestSeq
        wantPlay = true
        ended = false
        val ready = preloader?.link(track.id)
        if (ready != null) {
            // Prepared while the earlier track played (P8): no request and no silence in between.
            linkPending = false
            positionMs = pendingPositionMs
            loadedUid = track.uid
            low.load(track.id, ready.url, pendingPositionMs, playWhenReady = true)
            publish()
            return
        }
        linkPending = true
        if (loadedUid != null && loadedUid != track.uid) {
            // The earlier track goes silent at once, not after the answer.
            loadedUid = null
            low.unload()
        }
        positionMs = pendingPositionMs
        publish()
        scope.launch {
            val result = tracks.streamLink(track.id)
            if (released || seq != requestSeq) return@launch
            linkPending = false
            when (result) {
                is ApiResult.Success -> {
                    preloader?.remember(track.id, result.value)
                    loadedUid = track.uid
                    low.load(track.id, result.value.url, pendingPositionMs, playWhenReady = true)
                    publish()
                }
                is ApiResult.Failure -> {
                    val failure = result.failure
                    if (failure is ApiFailure.Http && failure.status in UNAVAILABLE) {
                        skipUnavailable()
                    } else {
                        stop(message = translator.translate(failure))
                    }
                }
            }
        }
    }

    /** A track that is gone or private leaves the queue. Every failure makes the queue shorter, so going
     * on ends by itself. */
    private fun skipUnavailable() {
        val before = queue
        val failed = queueCurrent(before) ?: return
        val after = queueRemoveAt(before, before.index)
        manual = manual - failed.uid
        val hasFollowing = before.index < before.items.size - 1
        when {
            after.items.isEmpty() -> {
                // Nothing is left.
                notice = translator.string(R.string.player_nothing_available)
                switchTo(after, autoplay = false)
            }
            hasFollowing -> {
                // The next track sits at the place of the removed one.
                notice = translator.string(R.string.player_skipped)
                switchTo(after, autoplay = true)
            }
            else -> {
                // It was the last: stops at the one before, from the history, without asking for a link.
                notice = translator.string(R.string.player_skipped)
                wantPlay = false
                switchTo(after, autoplay = false)
            }
        }
    }

    /** Pauses, drops the request for a link and shows [message] if there is one. */
    private fun stop(message: String? = null, persist: Boolean = true) {
        refreshPosition()
        wantPlay = false
        linkPending = false
        requestSeq++
        low.pause()
        if (message != null) notice = message
        publish()
        if (persist) scheduleSave()
    }

    /** Drops the link from [low], which stops the sound. */
    private fun unloadLink() {
        requestSeq++
        linkPending = false
        loadedUid = null
        low.unload()
    }

    private fun handleStateChanged() {
        if (released) return
        val track = queueCurrent(queue)
        if (track != null && loadedUid == track.uid) {
            if (low.isPlaying) {
                // It started.
                wantPlay = true
                ended = false
            } else if (!low.isBuffering && wantPlay && !linkPending) {
                // A pause from outside (headphones, lost audio focus) ends the wish to play too.
                wantPlay = false
                refreshPosition()
                scheduleSave()
            }
        }
        publish()
    }

    private fun handleEnded() {
        if (released) return
        val track = queueCurrent(queue) ?: return
        if (loadedUid != track.uid) return
        refreshPosition()
        listens?.end(ListenEnd.Complete, positionMs)
        val following = afterEnded(queue)
        if (following != null) {
            switchTo(following, autoplay = true)
            return
        }
        // The end of the queue: stops at the last track, at its end.
        stop(persist = false)
        ended = true
        positionMs = currentDurationMs() ?: positionMs
        publish()
        scheduleSave()
    }

    private fun handleError() {
        if (released) return
        val track = queueCurrent(queue) ?: return
        if (loadedUid != track.uid) return
        val position = low.positionMs().coerceAtLeast(0)
        val now = clock.nowMillis()
        // The second failure of the same track within 10 s: no new link this time (P3).
        val recentlyRefreshed = refreshedUid == track.uid && now - refreshedAt < REFRESH_INTERVAL_MS
        // The next play asks for a new link and starts where the error was.
        preloader?.forgetLink(track.id)
        loadedUid = null
        pendingPositionMs = position
        positionMs = position
        if (recentlyRefreshed) {
            stop(message = translator.string(R.string.player_playback_failed))
            return
        }
        // The link has probably expired: a new one, from the same position.
        refreshedUid = track.uid
        refreshedAt = now
        if (wantPlay) loadAndPlay(track) else publish()
    }

    /** The position from [low] when it has the current track loaded. */
    private fun refreshPosition() {
        val track = queueCurrent(queue) ?: return
        if (loadedUid == track.uid && !ended) positionMs = low.positionMs().coerceAtLeast(0)
    }

    private fun currentDurationMs(): Long? {
        val track = queueCurrent(queue) ?: return null
        if (loadedUid == track.uid) low.durationMs()?.let { return it }
        return track.durationSeconds?.let { Math.round(it * 1000) }
    }

    private fun buildState(): PlayerUiState {
        val track = queueCurrent(queue)
        val loaded = track != null && loadedUid == track.uid
        val status = when {
            track == null -> PlaybackStatus.Idle
            ended -> PlaybackStatus.Ended
            // With wantPlay: after pause() it is not Playing, even before the player says so.
            loaded && wantPlay && low.isPlaying -> PlaybackStatus.Playing
            // Also right after load(), before the player reports anything.
            loaded && wantPlay -> PlaybackStatus.Buffering
            else -> PlaybackStatus.Paused
        }
        return PlayerUiState(
            queue = queue,
            manual = manual,
            source = source,
            status = status,
            positionMs = if (track == null) 0 else positionMs,
            durationMs = currentDurationMs(),
            isPreparing = linkPending,
            notice = notice,
        )
    }

    private fun publish() {
        if (released) return
        val next = buildState()
        _state.value = next
        val track = next.current
        if (track != null && next.status == PlaybackStatus.Playing) {
            listens?.playing(track, positionMs)
            preloader?.prepare(track.id, queueNext(queue)?.let(::queueCurrent)?.id, queuePrev(queue)?.let(::queueCurrent)?.id)
        } else {
            listens?.paused()
        }
        syncTicker()
    }

    /** After a change of the queue, `manual` or `source`. */
    private fun changed() {
        publish()
        scheduleSave()
    }

    private fun snapshot(): Persisted = Persisted(
        queue = queue,
        positionMs = if (queueCurrent(queue) == null) 0 else positionMs,
        volume = 1f,
        source = source,
        manual = manual.toList(),
    )

    /** Writes in the order of the calls, each with the state at that moment. */
    private fun scheduleSave() {
        val p = snapshot()
        val previous = saveJob
        saveJob = scope.launch {
            previous?.join()
            store.save(p)
        }
    }

    /** The position every 500 ms and a write about every 5 s, only while playing. */
    private fun syncTicker() {
        val track = queueCurrent(queue)
        val running = !released && track != null && loadedUid == track.uid && wantPlay && low.isPlaying
        if (running && tickJob?.isActive != true) {
            tickJob = scope.launch {
                var ticks = 0
                while (true) {
                    delay(TICK_MS)
                    if (released) break
                    refreshPosition()
                    _state.value = buildState()
                    if (++ticks % SAVE_EVERY_TICKS == 0) store.save(snapshot())
                }
            }
        } else if (!running) {
            tickJob?.cancel()
            tickJob = null
        }
    }

    companion object {

        private val UNAVAILABLE = setOf(403, 404, 409, 422)
        private const val REFRESH_INTERVAL_MS = 10_000L
        private const val TICK_MS = 500L
        private const val SAVE_EVERY_TICKS = 10
    }
}
