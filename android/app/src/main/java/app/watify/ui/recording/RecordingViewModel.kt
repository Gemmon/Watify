package app.watify.ui.recording

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingsRepository
import app.watify.player.PlaybackStatus
import app.watify.player.MusicPlayer
import app.watify.player.PlayerUiState
import app.watify.player.queue.trackFrom
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaybackUi(
    /** Ten ekran pokazuje bieżący utwór kolejki. */
    val isCurrent: Boolean = false,
    /** isCurrent → z player.state; inaczej Idle. */
    val status: PlaybackStatus = PlaybackStatus.Idle,
    /** isCurrent → z player.state; inaczej 0. */
    val positionMs: Long = 0,
    /** isCurrent → player.state.durationMs; inaczej `recording.durationSeconds * 1000` (null bez nagrania). */
    val durationMs: Long? = null,
    /** isCurrent && player.state.isActive. */
    val isActive: Boolean = false,
    val isPreparing: Boolean = false,
    /** = isCurrent (przewijanie tylko bieżącego). */
    val canSeek: Boolean = false,
    /** PN11: = isCurrent (Poprzednie zawsze działa dla bieżącego — cofa na początek albo do poprzedniego). */
    val canPrevious: Boolean = false,
    /** PN11: isCurrent && player.state.hasNext. */
    val canNext: Boolean = false,
)

data class RecordingUiState(
    val isLoading: Boolean = true,
    val recording: Recording? = null,
    val notFound: Boolean = false,
    /** Błąd ładowania szczegółów (poza 404). */
    val error: String? = null,
    val playback: PlaybackUi = PlaybackUi(),
)

/** Szczegóły i odtwarzanie — PL w docs/mobile-spec.md. */
class RecordingViewModel(
    private val recordingId: String,
    private val recordings: RecordingsRepository,
    private val player: MusicPlayer,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(RecordingUiState())
    val uiState: StateFlow<RecordingUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var reloadJob: Job? = null

    /** Ostatnia znana sesja (RL5–RL7); [sessionKnown] = false przed pierwszym onSessionChanged. */
    private var sessionKnown = false
    private var sessionUserId: String? = null

    init {
        load()
        // PN5–PN6: playback liczony z player.state i wczytanego nagrania.
        viewModelScope.launch {
            combine(player.state, _uiState.map { it.recording }.distinctUntilChanged()) { state, recording ->
                playbackFor(state, recording)
            }.collect { playback -> _uiState.update { it.copy(playback = playback) } }
        }
    }

    fun retry() {
        if (loadJob?.isActive == true) return
        load()
    }

    /** PN2–PN4. */
    fun onPlayPause() {
        val recording = _uiState.value.recording ?: return // PN4
        if (isCurrent(player.state.value)) {
            player.togglePlayPause() // PN3
        } else {
            player.playNow(trackFrom(recording)) // PN2
        }
    }

    /** PN7–PN8. */
    fun onSeek(positionMs: Long) {
        val state = player.state.value
        if (!isCurrent(state)) return // PN8
        val max = state.durationMs ?: Long.MAX_VALUE
        player.seekTo(positionMs.coerceIn(0, max.coerceAtLeast(0))) // PN7
    }

    /** PN12. */
    fun onPrevious() {
        if (isCurrent(player.state.value)) player.previous()
    }

    /** PN13. */
    fun onNext() {
        val state = player.state.value
        if (isCurrent(state) && state.hasNext) player.next()
    }

    /** PN9. */
    fun onEnqueue() {
        val recording = _uiState.value.recording ?: return
        player.enqueue(trackFrom(recording))
    }

    private fun isCurrent(state: PlayerUiState): Boolean = state.current?.id == recordingId

    private fun playbackFor(state: PlayerUiState, recording: Recording?): PlaybackUi =
        if (isCurrent(state)) {
            PlaybackUi(
                isCurrent = true,
                status = state.status,
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                isActive = state.isActive,
                isPreparing = state.isPreparing,
                canSeek = true,
                canPrevious = true, // PN11
                canNext = state.hasNext, // PN11
            )
        } else {
            PlaybackUi(durationMs = recording?.durationSeconds?.let { (it * 1000).toLong() })
        }

    /** RL1–RL4: ciche ponowne pobranie szczegółów (np. po zmianie sesji). */
    fun reload() {
        // RL3: w trakcie pierwszego ładowania / retry albo innego reload — nic.
        if (loadJob?.isActive == true || reloadJob?.isActive == true) return
        // RL4: bez wczytanego nagrania od tego jest retry().
        if (_uiState.value.recording == null) return
        reloadJob = viewModelScope.launch {
            val result = recordings.get(recordingId)
            // RL2: porażka cicha — zostają dotychczasowe dane.
            if (result is ApiResult.Success) _uiState.update { it.copy(recording = result.value) }
        }
    }

    /** RL5–RL7: ekran woła przy każdej zmianie sesji (null = gość). */
    fun onSessionChanged(userId: String?) {
        val changed = sessionKnown && userId != sessionUserId
        sessionKnown = true
        sessionUserId = userId
        if (changed) reload() // RL6; RL5, RL7 — tylko zapamiętanie
    }

    private fun load() {
        _uiState.update { it.copy(isLoading = true, error = null, notFound = false) }
        loadJob = viewModelScope.launch {
            when (val result = recordings.get(recordingId)) {
                is ApiResult.Success -> {
                    // PL2: bez linku — pobiera go silnik odtwarzacza przy Play.
                    _uiState.update { it.copy(isLoading = false, recording = result.value) }
                }
                is ApiResult.Failure -> {
                    val failure = result.failure
                    _uiState.update {
                        if (failure is ApiFailure.Http && failure.status == 404) {
                            it.copy(isLoading = false, notFound = true) // PL3
                        } else {
                            it.copy(isLoading = false, error = translator.translate(failure)) // PL4
                        }
                    }
                }
            }
        }
    }
}
