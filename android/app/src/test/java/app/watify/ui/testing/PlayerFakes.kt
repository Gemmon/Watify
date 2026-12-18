package app.watify.ui.testing

import app.watify.player.LowLevelPlayer
import app.watify.player.MusicPlayer
import app.watify.player.PlayerUiState
import app.watify.player.queue.Persisted
import app.watify.player.queue.PlayerStateStore
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

// Fałszywki odtwarzacza — etap 6 (EN, PV, PN w docs/mobile-spec.md).

/**
 * [LowLevelPlayer] rejestrujący wywołania jako teksty: `load(url,start,playWhenReady)`, `play`, `pause`,
 * `seekTo(ms)`, `unload`. Stan ([isPlaying], [isBuffering], [position], [duration]) ustawia test;
 * zdarzenia wysyła się do zarejestrowanego słuchacza metodami `emit…`.
 *
 * Fałszywka nie zmienia sama [isPlaying] przy `play()` (prawdziwy odtwarzacz robi to asynchronicznie,
 * po zbuforowaniu) — test woła [emitPlaying]. `pause()` / `unload()` ustawiają `isPlaying = false`
 * bez powiadomienia; `load` i `seekTo` ustawiają [position].
 */
class FakeLowLevelPlayer : LowLevelPlayer {
    var listener: LowLevelPlayer.Listener? = null
        private set
    val calls = mutableListOf<String>()

    override var isPlaying: Boolean = false
    override var isBuffering: Boolean = false
    var position: Long = 0
    var duration: Long? = null

    override fun setListener(listener: LowLevelPlayer.Listener?) {
        this.listener = listener
    }

    override fun positionMs(): Long = position
    override fun durationMs(): Long? = duration

    override fun load(trackId: String, url: String, startPositionMs: Long, playWhenReady: Boolean) {
        calls += "load($url,$startPositionMs,$playWhenReady)"
        position = startPositionMs
    }

    override fun play() {
        calls += "play"
    }

    override fun pause() {
        calls += "pause"
        isPlaying = false
    }

    override fun seekTo(positionMs: Long) {
        calls += "seekTo($positionMs)"
        position = positionMs
    }

    override fun setSpeed(speed: Float) {
        calls += "speed($speed)"
    }

    override fun unload() {
        calls += "unload"
        isPlaying = false
        isBuffering = false
    }

    /** Odtwarzacz zaczął (albo przestał) grać. */
    fun emitPlaying(playing: Boolean = true) {
        isPlaying = playing
        if (playing) isBuffering = false
        listener?.onStateChanged()
    }

    fun emitBuffering() {
        isPlaying = false
        isBuffering = true
        listener?.onStateChanged()
    }

    fun emitStateChanged() {
        listener?.onStateChanged()
    }

    fun emitEnded() {
        isPlaying = false
        isBuffering = false
        listener?.onEnded()
    }

    fun emitError() {
        isPlaying = false
        isBuffering = false
        listener?.onError()
    }

    fun loads(): List<String> = calls.filter { it.startsWith("load(") }
}

/**
 * [PlayerStateStore] w pamięci; [saves] — wszystkie zapisy w kolejności. Gdy [loadGate] nie jest null,
 * `load()` czeka na jego uzupełnienie (EN55: komenda przed zakończeniem `restore()`).
 */
class FakePlayerStateStore(var persisted: Persisted = Persisted()) : PlayerStateStore {
    val saves = mutableListOf<Persisted>()
    var loadCount = 0
    var asked = false
    var loadGate: CompletableDeferred<Unit>? = null

    override suspend fun load(): Persisted {
        loadCount++
        val snapshot = persisted // stan z chwili odczytu (zapisy w trakcie czekania go nie zmieniają)
        loadGate?.await()
        return snapshot
    }

    override suspend fun save(p: Persisted) {
        saves += p
        persisted = p
    }

    override suspend fun notificationPermissionAsked(): Boolean = asked

    override suspend fun markNotificationPermissionAsked() {
        asked = true
    }
}

/** [MusicPlayer] z rejestrem wywołań i sterowalnym [state]. */
class FakeMusicPlayer(initial: PlayerUiState = PlayerUiState()) : MusicPlayer {
    sealed interface Call {
        data class PlayList(val tracks: List<QueueTrack>, val start: Int, val source: QueueSource?) : Call
        data class PlayNow(val track: QueueTrack) : Call
        data class Enqueue(val track: QueueTrack) : Call
        data class JumpTo(val index: Int) : Call
        data object Next : Call
        data object Previous : Call
        data class RemoveAt(val index: Int) : Call
        data class Move(val from: Int, val to: Int) : Call
        data object ClearManual : Call
        data class PlaylistItemsAdded(val playlistId: String, val tracks: List<QueueTrack>) : Call
        data object Play : Call
        data object Pause : Call
        data object TogglePlayPause : Call
        data class SeekTo(val positionMs: Long) : Call
        data object DismissNotice : Call
    }

    override val state = MutableStateFlow(initial)
    val calls = mutableListOf<Call>()

    override fun playList(tracks: List<QueueTrack>, start: Int, source: QueueSource?) {
        calls += Call.PlayList(tracks, start, source)
    }
    override fun playNow(track: QueueTrack) { calls += Call.PlayNow(track) }
    override fun enqueue(track: QueueTrack) { calls += Call.Enqueue(track) }
    override fun jumpTo(index: Int) { calls += Call.JumpTo(index) }
    override fun next() { calls += Call.Next }
    override fun previous() { calls += Call.Previous }
    override fun removeAt(index: Int) { calls += Call.RemoveAt(index) }
    override fun move(from: Int, to: Int) { calls += Call.Move(from, to) }
    override fun clearManual() { calls += Call.ClearManual }
    override fun playlistItemsAdded(playlistId: String, tracks: List<QueueTrack>) {
        calls += Call.PlaylistItemsAdded(playlistId, tracks)
    }
    override fun play() { calls += Call.Play }
    override fun pause() { calls += Call.Pause }
    override fun togglePlayPause() { calls += Call.TogglePlayPause }
    override fun seekTo(positionMs: Long) { calls += Call.SeekTo(positionMs) }
    override fun dismissNotice() { calls += Call.DismissNotice }
}

/** Utwór kolejki do testów: `uid = "u$name"`, `id = "r$name"`. */
fun qt(name: String, durationSeconds: Double? = 100.0) = QueueTrack(
    uid = "u$name",
    id = "r$name",
    title = "Tytuł $name",
    ownerId = "o$name",
    ownerName = "Autor $name",
    durationSeconds = durationSeconds,
)
