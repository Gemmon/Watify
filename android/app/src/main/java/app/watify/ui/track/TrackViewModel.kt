package app.watify.ui.track

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.tracks.PeaksRepository
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.TracksRepository
import app.watify.player.MusicPlayer
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.player.queue.enqueue
import app.watify.player.queue.playNow
import app.watify.player.queue.trackFrom
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaybackUi(
    /** The track on this screen is the current one of the queue. */
    val isCurrent: Boolean = false,
    /** From the player for the current track, else Idle. */
    val status: PlaybackStatus = PlaybackStatus.Idle,
    /** From the player for the current track, else 0. */
    val positionMs: Long = 0,
    /** From the player for the current track, else the length of the track; null without one. */
    val durationMs: Long? = null,
    /** isCurrent && player.state.isActive. */
    val isActive: Boolean = false,
    val isPreparing: Boolean = false,
    /** False for a track without audio to play, such as a draft or a rejected one (T7). */
    val canPlay: Boolean = true,
    /** Only the current track can be sought. */
    val canSeek: Boolean = false,
    /** Previous always works for the current track: it goes to its start or to the one before. */
    val canPrevious: Boolean = false,
    /** There is a track after the current one. */
    val canNext: Boolean = false,
)

data class TrackUiState(
    val isLoading: Boolean = true,
    val track: Track? = null,
    val notFound: Boolean = false,
    /** Why the track could not be loaded, unless it does not exist. */
    val error: String? = null,
    val playback: PlaybackUi = PlaybackUi(),
    /** For the waveform; null draws a plain seek bar. */
    val peaks: List<Float>? = null,
    /** "More like this"; empty hides the section. */
    val similar: List<Track> = emptyList(),
)

/** One track and its playback. */
class TrackViewModel(
    private val trackId: String,
    private val tracks: TracksRepository,
    private val player: MusicPlayer,
    private val peaks: PeaksRepository,
    private val translator: ErrorTranslator,
    /** A track read before (P8): it shows at once and is read again behind it. */
    private val known: (trackId: String) -> Track? = { null },
) : ViewModel() {
    private val _uiState = MutableStateFlow(TrackUiState())
    val uiState: StateFlow<TrackUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var reloadJob: Job? = null
    private var analysisJob: Job? = null

    /** The last known session; [sessionKnown] is false before the first onSessionChanged. */
    private var sessionKnown = false
    private var sessionUserId: String? = null

    init {
        load()
        // Worked out from the player's state and the loaded track.
        viewModelScope.launch {
            combine(player.state, _uiState.map { it.track }.distinctUntilChanged()) { state, track ->
                playbackFor(state, track)
            }.collect { playback -> _uiState.update { it.copy(playback = playback) } }
        }
    }

    fun retry() {
        if (loadJob?.isActive == true) return
        load()
    }

    fun onPlayPause() {
        val track = _uiState.value.track ?: return
        if (isCurrent(player.state.value)) {
            player.togglePlayPause()
        } else if (track.isPlayable) {
            player.playNow(trackFrom(track))
        }
    }

    fun onSeek(positionMs: Long) {
        val state = player.state.value
        if (!isCurrent(state)) return
        val max = state.durationMs ?: Long.MAX_VALUE
        player.seekTo(positionMs.coerceIn(0, max.coerceAtLeast(0)))
    }

    fun onPrevious() {
        if (isCurrent(player.state.value)) player.previous()
    }

    fun onNext() {
        val state = player.state.value
        if (isCurrent(state) && state.hasNext) player.next()
    }

    fun onEnqueue() {
        val track = _uiState.value.track?.takeIf { it.isPlayable } ?: return
        player.enqueue(trackFrom(track))
    }

    private fun isCurrent(state: PlayerUiState): Boolean = state.current?.id == trackId

    private fun playbackFor(state: PlayerUiState, track: Track?): PlaybackUi =
        if (isCurrent(state)) {
            PlaybackUi(
                isCurrent = true,
                status = state.status,
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                isActive = state.isActive,
                isPreparing = state.isPreparing,
                canSeek = true,
                canPrevious = true,
                canNext = state.hasNext,
            )
        } else {
            PlaybackUi(
                durationMs = track?.durationSeconds?.let { (it * 1000).toLong() },
                canPlay = track?.isPlayable != false,
            )
        }

    /** Reads the track again without showing it, for example after a login. */
    fun reload() {
        if (loadJob?.isActive == true || reloadJob?.isActive == true) return
        // Without a loaded track that is the job of retry().
        if (_uiState.value.track == null) return
        reloadJob = viewModelScope.launch {
            val result = tracks.get(trackId)
            // A failure stays silent: the screen keeps what it has.
            if (result is ApiResult.Success) _uiState.update { it.copy(track = result.value) }
        }
    }

    /** [userId] is null for a guest. */
    fun onSessionChanged(userId: String?) {
        val changed = sessionKnown && userId != sessionUserId
        sessionKnown = true
        sessionUserId = userId
        if (changed) reload()
    }

    private fun load() {
        val ready = known(trackId)
        _uiState.update { it.copy(isLoading = ready == null, error = null, notFound = false, track = ready ?: it.track) }
        ready?.let(::loadPeaks)
        loadJob = viewModelScope.launch {
            when (val result = tracks.get(trackId)) {
                is ApiResult.Success -> {
                    // Without a link: the engine asks for it at play.
                    _uiState.update { it.copy(isLoading = false, track = result.value) }
                    loadExtras(result.value)
                    awaitAnalysis()
                }
                is ApiResult.Failure -> {
                    val failure = result.failure
                    _uiState.update {
                        if (failure is ApiFailure.Http && failure.status == 404) {
                            it.copy(isLoading = false, notFound = true)
                        } else if (ready != null) {
                            // The screen keeps what it shows.
                            it
                        } else {
                            it.copy(isLoading = false, error = translator.translate(failure))
                        }
                    }
                }
            }
        }
    }

    /**
     * Genre and tempo come a few seconds after the track can be played, so it is read again until then (T6),
     * and so is a track that cannot be played yet (T7).
     */
    private fun awaitAnalysis() {
        if (analysisJob?.isActive == true) return
        analysisJob = viewModelScope.launch {
            var wait = FIRST_ANALYSIS_POLL_MS
            var waited = 0L
            while (_uiState.value.track?.isInProgress == true && waited < ANALYSIS_POLL_LIMIT_MS) {
                delay(wait)
                waited += wait
                wait = (wait * 3 / 2).coerceAtMost(LONGEST_ANALYSIS_POLL_MS)
                val track = (tracks.get(trackId) as? ApiResult.Success)?.value ?: continue
                val before = _uiState.value.track
                if (track.isInProgress && track.status == before?.status) continue
                _uiState.update { it.copy(track = track) }
                if (track.isPlayable && before?.isPlayable == false) loadExtras(track)
            }
        }
    }

    /** The waveform and the similar tracks: nice to have, so their failures stay silent. */
    private fun loadExtras(track: Track) {
        loadPeaks(track)
        if (track.status != TrackStatus.Published) return
        viewModelScope.launch {
            (tracks.similar(trackId) as? ApiResult.Success)?.let { r -> _uiState.update { it.copy(similar = r.value) } }
        }
    }

    private fun loadPeaks(track: Track) {
        viewModelScope.launch {
            val found = peaks.peaks(track)
            _uiState.update { it.copy(peaks = found) }
        }
    }

    /** The owner corrected or published the track. */
    fun onTrackChanged(track: Track) {
        _uiState.update { it.copy(track = track) }
        awaitAnalysis()
    }

    private companion object {
        const val FIRST_ANALYSIS_POLL_MS = 2_000L
        const val LONGEST_ANALYSIS_POLL_MS = 10_000L
        const val ANALYSIS_POLL_LIMIT_MS = 10 * 60 * 1000L
    }
}
