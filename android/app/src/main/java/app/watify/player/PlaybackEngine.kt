package app.watify.player

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.error.ErrorTranslator
import app.watify.data.recordings.RecordingsRepository
import app.watify.player.queue.EMPTY_QUEUE
import app.watify.player.queue.Persisted
import app.watify.player.queue.PlayerStateStore
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.player.queue.afterEnded
import app.watify.player.queue.enqueueAll
import app.watify.player.queue.enqueueManual
import app.watify.player.queue.moveItem
import app.watify.player.queue.shouldRestart
import app.watify.player.queue.skipCurrent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import app.watify.player.queue.clearManual as queueClearManual
import app.watify.player.queue.current as queueCurrent
import app.watify.player.queue.jumpSkipping as queueJumpSkipping
import app.watify.player.queue.next as queueNext
import app.watify.player.queue.playList as queuePlayList
import app.watify.player.queue.playNow as queuePlayNow
import app.watify.player.queue.prev as queuePrev
import app.watify.player.queue.removeAt as queueRemoveAt

/**
 * Logika odtwarzacza w serwisie — EN w docs/mobile-spec.md (odpowiednik webowego PlayerProvider).
 * Bez zależności od Androida; wszystkie wywołania (także z [low]) na jednym wątku (w serwisie: główny).
 */
class PlaybackEngine(
    private val low: LowLevelPlayer,
    private val recordings: RecordingsRepository,
    private val store: PlayerStateStore,
    private val translator: ErrorTranslator,
    private val clock: Clock,
    private val scope: CoroutineScope,
) : MusicPlayer {
    private val _state = MutableStateFlow(PlayerUiState())
    override val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var queue: QueueState = EMPTY_QUEUE
    /** Kolejność wstawiania zachowana (zapis jako lista). */
    private var manual: Set<String> = emptySet()
    private var source: QueueSource? = null
    private var notice: String? = null

    /** Pozycja pokazywana w stanie (odświeżana co 500 ms w trakcie grania, od razu przy przewinięciu). */
    private var positionMs: Long = 0
    /** Pozycja startowa bieżącego, gdy link nie jest wczytany (restore, przewinięcie przed Play, odświeżenie linku). */
    private var pendingPositionMs: Long = 0

    /** `uid` utworu, którego link jest wczytany w [low] (null — brak). */
    private var loadedUid: String? = null
    /** Numer bieżącego żądania o link — odpowiedzi na starsze są ignorowane (EN38). */
    private var requestSeq = 0
    private var linkPending = false
    /** Użytkownik chce, żeby grało (decyduje, czy Następne/Poprzednie/usunięcie wznawiają odtwarzanie). */
    private var wantPlay = false
    /** Koniec ostatniego utworu kolejki (EN21). */
    private var ended = false
    /** Ostatnie odświeżenie linku po błędzie (EN36–EN37). */
    private var refreshedUid: String? = null
    private var refreshedAt = 0L

    private var released = false
    /** Komenda przyszła przed końcem [restore] — wtedy zapisany stan nie nadpisuje nowszego. */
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

    // --- Cykl życia ---------------------------------------------------------------------------

    /** EN1–EN2: wczytuje stan z [store], wstrzymany, bez linku. */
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

    /** Natychmiastowy zapis (pauza, onDestroy serwisu). */
    suspend fun persistNow() {
        if (!released) refreshPosition()
        store.save(snapshot())
    }

    /** EN47: odłącza od [low], kończy pętle i oczekujące żądania. */
    fun release() {
        if (released) return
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
            // EN7: to samo nagranie — tylko wznowienie, gdy nie gra.
            if (!buildState().isActive) play()
            return
        }
        if (queue.items.isEmpty()) source = null
        manual = manual + track.uid
        if (cur != null && buildState().status != PlaybackStatus.Ended) {
            // EN6' (29.11): przerwany bieżący to pominięcie — znika z kolejki, nowy utwór wchodzi na jego miejsce.
            manual = manual - cur.uid
            val items = queue.items.toMutableList()
            items[queue.index] = track
            switchTo(QueueState(items, queue.index), autoplay = true)
            return
        }
        // Bez bieżącego albo po naturalnym końcu (Ended) — jak dotąd: bieżący zostaje w historii.
        switchTo(queuePlayNow(queue, track), autoplay = true)
    }

    override fun enqueue(track: QueueTrack) {
        if (!begin()) return
        // Q21: miejsce wyznacza zbiór sprzed dopisania tego utworu.
        queue = enqueueManual(queue, track, manual)
        manual = manual + track.uid
        changed()
    }

    override fun jumpTo(index: Int) {
        if (!begin()) return
        if (index !in queue.items.indices) return
        val cur = queueCurrent(queue)
        if (queue.items[index].uid == cur?.uid) {
            // EN52: ten sam indeks — wznowienie.
            play()
            return
        }
        // EN22': skok w przód pomija bieżący — znika z kolejki i z `manual`.
        if (cur != null && index > queue.index) manual = manual - cur.uid
        switchTo(queueJumpSkipping(queue, index), autoplay = true)
    }

    override fun next() {
        if (!begin()) return
        val cur = queueCurrent(queue)
        if (cur == null) {
            // EN15a: bez bieżącego — start od pierwszego, nic nie jest usuwane.
            val following = queueNext(queue) ?: return
            switchTo(following, autoplay = wantsPlayback())
            return
        }
        // EN14'–EN16': pominięty bieżący znika z kolejki i z `manual`; na ostatnim — nic.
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
        // EN28': historia i bieżący zostają razem ze znaczkiem „Dodane”.
        queue = queueClearManual(queue, manual)
        val remaining = queue.items.mapTo(HashSet()) { it.uid }
        manual = manual.filterTo(LinkedHashSet()) { it in remaining }
        changed()
    }

    override fun playlistItemsAdded(playlistId: String, tracks: List<QueueTrack>) {
        if (!begin()) return
        // EN29–EN30: tylko dla grającej playlisty; odtwarzanie się nie zmienia.
        if (source != QueueSource.Playlist(playlistId) || tracks.isEmpty()) return
        queue = enqueueAll(queue, tracks)
        changed()
    }

    override fun play() {
        if (!begin()) return
        val track = queueCurrent(queue)
        if (track == null) {
            // EN10: kolejka bez bieżącego — start od pierwszego.
            val first = queueNext(queue)
            if (first != null) switchTo(first, autoplay = true)
            return
        }
        if (linkPending) return
        if (loadedUid == track.uid) {
            wantPlay = true
            if (ended) {
                // EN21: po końcu kolejki — od początku bieżącego (link nadal ważny).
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
            // EN40: link niewczytany — pozycja startowa przy Play.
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

    // --- Wewnętrzne ----------------------------------------------------------------------------

    /** false po [release]; inaczej oznacza, że stan zmienia się po restore. */
    private fun begin(): Boolean {
        if (released) return false
        touched = true
        return true
    }

    private fun wantsPlayback(): Boolean = wantPlay || buildState().isActive

    /** Zmiana bieżącego: gra dalej, jeśli grało, inaczej tylko przełącza (link pobierany leniwie). */
    private fun switchTo(state: QueueState, autoplay: Boolean) {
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

    /** „Wczytaj i graj”: pobiera podpisany link i startuje od [pendingPositionMs]. */
    private fun loadAndPlay(track: QueueTrack) {
        val seq = ++requestSeq
        wantPlay = true
        linkPending = true
        ended = false
        if (loadedUid != null && loadedUid != track.uid) {
            // Poprzedni utwór milknie od razu, nie dopiero po odpowiedzi.
            loadedUid = null
            low.unload()
        }
        positionMs = pendingPositionMs
        publish()
        scope.launch {
            val result = recordings.streamLink(track.id)
            if (released || seq != requestSeq) return@launch
            linkPending = false
            when (result) {
                is ApiResult.Success -> {
                    loadedUid = track.uid
                    low.load(result.value.url, pendingPositionMs, playWhenReady = true)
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

    /** EN31'–EN33': nagranie usunięte lub prywatne — znika z kolejki; każda porażka skraca kolejkę,
     *  więc przechodzenie dalej kończy się samo. */
    private fun skipUnavailable() {
        val before = queue
        val failed = queueCurrent(before) ?: return
        val after = queueRemoveAt(before, before.index)
        manual = manual - failed.uid
        val hasFollowing = before.index < before.items.size - 1
        when {
            after.items.isEmpty() -> {
                // EN32': nic nie zostało — Idle.
                notice = NOTHING_AVAILABLE
                switchTo(after, autoplay = false)
            }
            hasFollowing -> {
                // EN31': na miejscu usuniętego jest następny.
                notice = SKIPPED
                switchTo(after, autoplay = true)
            }
            else -> {
                // EN33': był ostatni — zatrzymanie na poprzednim (z historii), bez pobierania linku.
                notice = SKIPPED
                wantPlay = false
                switchTo(after, autoplay = false)
            }
        }
    }

    /** Zatrzymanie: pauza, anulowanie żądania o link, opcjonalny komunikat. */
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

    /** Usuwa link z [low] (bez odtwarzania). */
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
                // EN35: udany start.
                wantPlay = true
                ended = false
            } else if (!low.isBuffering && wantPlay && !linkPending) {
                // Pauza z zewnątrz (słuchawki, utrata fokusu audio) też kończy chęć grania.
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
        val following = afterEnded(queue)
        if (following != null) {
            switchTo(following, autoplay = true)
            return
        }
        // EN21: koniec kolejki — zatrzymanie na ostatnim utworze, pozycja na końcu.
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
        // Druga porażka tego samego utworu w ciągu 10 s — bez kolejnego odświeżania (EN37).
        val recentlyRefreshed = refreshedUid == track.uid && now - refreshedAt < REFRESH_INTERVAL_MS
        // Link do ponownego pobrania przy następnym Play, od miejsca błędu.
        loadedUid = null
        pendingPositionMs = position
        positionMs = position
        if (recentlyRefreshed) {
            stop(message = PLAYBACK_FAILED)
            return
        }
        // EN36: prawdopodobnie wygasł link — nowy i wznowienie od tego samego miejsca.
        refreshedUid = track.uid
        refreshedAt = now
        if (wantPlay) loadAndPlay(track) else publish()
    }

    /** Pozycja z [low], gdy link bieżącego jest wczytany. */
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
            // wantPlay: po pause() nie pokazujemy Playing, zanim odtwarzacz zgłosi zmianę.
            loaded && wantPlay && low.isPlaying -> PlaybackStatus.Playing
            // EN46; także tuż po load(), zanim odtwarzacz zgłosi stan.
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
        _state.value = buildState()
        syncTicker()
    }

    /** Zmiana kolejki, `manual` lub `source` (EN43). */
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

    /** Zapisy w kolejności wywołań; każdy z migawką z chwili wywołania. */
    private fun scheduleSave() {
        val p = snapshot()
        val previous = saveJob
        saveJob = scope.launch {
            previous?.join()
            store.save(p)
        }
    }

    /** EN41–EN42: pozycja co 500 ms, zapis co ~5 s — tylko w trakcie grania. */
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
        const val SKIPPED = "Pominięto niedostępne nagranie"
        const val NOTHING_AVAILABLE = "Żadne nagranie z kolejki nie jest dostępne"
        const val PLAYBACK_FAILED = "Nie udało się odtworzyć nagrania"

        private val UNAVAILABLE = setOf(403, 404, 422)
        private const val REFRESH_INTERVAL_MS = 10_000L
        private const val TICK_MS = 500L
        private const val SAVE_EVERY_TICKS = 10
    }
}
