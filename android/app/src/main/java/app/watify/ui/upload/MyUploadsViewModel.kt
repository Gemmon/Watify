package app.watify.ui.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackEditingRepository
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.TracksRepository
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadStage
import app.watify.data.upload.UploadsRepository
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MyUploadsUiState(
    val isGuest: Boolean = false,
    /** The user's tracks in every state, from any device. */
    val list: PagedState<Track> = PagedState(isLoading = true),
    /** The uploads made on this device (U10). */
    val jobs: List<UploadJob> = emptyList(),
    /** Tracks being published or discarded. */
    val busy: Set<String> = emptySet(),
    /** Why that failed, by the id of the track. */
    val errors: Map<String, String> = emptyMap(),
    /** The draft to discard, once the user confirms. */
    val confirmDiscard: Track? = null,
) {
    /** The upload on this device that fills the draft [track]; null once the server has the file. */
    fun jobOf(track: Track): UploadJob? =
        if (track.status == TrackStatus.Draft) jobs.firstOrNull { it.trackId == track.id } else null

    /** Unfinished uploads of this device the list does not have: no draft yet, or a newer one. */
    val unlisted: List<UploadJob>
        get() {
            val listed = list.items.mapTo(HashSet()) { it.id }
            return jobs.filter { job ->
                val id = job.trackId
                job.stage !in DONE && if (id == null) true else !list.isLoading && id !in listed
            }
        }

    /** Tracks whose state changes by itself: the server works on them, or is about to see their file. */
    internal val pendingIds: Set<String>
        get() = list.items.filter { track ->
            when (track.status) {
                TrackStatus.Uploaded, TrackStatus.Processing -> true
                TrackStatus.Draft -> jobOf(track)?.stage in SENT
                else -> false
            }
        }.mapTo(LinkedHashSet()) { it.id }

    private companion object {
        val DONE = setOf(UploadStage.Ready, UploadStage.Published)
        val SENT = DONE + UploadStage.Processing
    }
}

/** Every track the signed-in user has uploaded, on any device: rule U10 in docs/mobile/android-contract.md. */
class MyUploadsViewModel(
    private val account: AccountRepository,
    private val tracks: TracksRepository,
    private val editing: TrackEditingRepository,
    private val uploads: UploadsRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(MyUploadsUiState())
    val uiState: StateFlow<MyUploadsUiState> = _uiState.asStateFlow()

    private var userId: String? = null
    private var wasResumed = false

    private val pager = Pager(
        viewModelScope, translator, key = Track::id,
        onChange = { list -> _uiState.update { it.copy(list = list) } },
    ) { cursor -> tracks.mine(cursor = cursor) }

    init {
        viewModelScope.launch { account.session.collect(::onSession) }
        viewModelScope.launch {
            var known: Set<String>? = null
            uploads.uploads.collect { jobs ->
                _uiState.update { it.copy(jobs = jobs) }
                val ids = jobs.mapNotNullTo(HashSet()) { it.trackId }
                val before = known
                known = ids
                // A draft made since then is not in the list yet.
                if (before != null && userId != null) {
                    val listed = _uiState.value.list.items.mapTo(HashSet()) { it.id }
                    if (ids.any { it !in before && it !in listed }) pager.reload()
                }
            }
        }
    }

    fun refresh() = ifSignedIn { pager.refresh() }
    fun retry() = ifSignedIn { pager.retry() }
    fun loadMore() = ifSignedIn { pager.loadMore() }

    /** Coming back to the screen may follow a change made on another one; entering it already reads the list. */
    fun onResume() {
        if (wasResumed) refresh()
        wasResumed = true
    }

    /** Reads the tracks that are being processed until they settle (U8); runs while the screen is in front. */
    suspend fun pollPending() {
        uiState.map { it.pendingIds }.distinctUntilChanged().collectLatest { ids ->
            if (ids.isEmpty()) return@collectLatest
            var wait = FIRST_POLL_MS
            var waited = 0L
            while (waited < POLL_LIMIT_MS) {
                delay(wait)
                waited += wait
                wait = (wait * 3 / 2).coerceAtMost(LONGEST_POLL_MS)
                // A failure stays silent: the next round asks again.
                ids.forEach { id -> (tracks.get(id) as? ApiResult.Success)?.let { replace(it.value) } }
            }
        }
    }

    /** U9. */
    fun publish(track: Track) = change(track.id) {
        when (val result = tracks.publish(track.id)) {
            is ApiResult.Success -> {
                replace(result.value)
                uploads.onPublished(track.id)
                null
            }
            is ApiResult.Failure -> result.failure
        }
    }

    fun requestDiscard(track: Track) = _uiState.update { it.copy(confirmDiscard = track) }
    fun cancelDiscard() = _uiState.update { it.copy(confirmDiscard = null) }

    /** Stops this device's upload first: otherwise it would go on filling a draft that is gone. */
    fun confirmDiscard() {
        val track = _uiState.value.confirmDiscard ?: return
        cancelDiscard()
        change(track.id) {
            _uiState.value.jobs.filter { it.trackId == track.id }.forEach { uploads.dismiss(it.id) }
            val failure = (editing.delete(track.id) as? ApiResult.Failure)?.failure
            // Already gone is what was asked for.
            if (failure == null || (failure as? ApiFailure.Http)?.status == 404) {
                pager.edit { items -> items.filterNot { it.id == track.id } }
                null
            } else {
                failure
            }
        }
    }

    /** Runs [action] unless the track is busy already; the failure it returns shows at the track. */
    private fun change(id: String, action: suspend () -> ApiFailure?) {
        if (id in _uiState.value.busy) return
        _uiState.update { it.copy(busy = it.busy + id, errors = it.errors - id) }
        viewModelScope.launch {
            val failure = action()
            _uiState.update {
                it.copy(
                    busy = it.busy - id,
                    errors = if (failure == null) it.errors else it.errors + (id to translator.translate(failure)),
                )
            }
        }
    }

    private fun replace(track: Track) = pager.edit { items -> items.map { if (it.id == track.id) track else it } }

    private fun ifSignedIn(action: () -> Unit) {
        if (userId != null) action()
    }

    private fun onSession(session: SessionState) {
        val id = (session as? SessionState.LoggedIn)?.user?.id
        if (id != null && id == userId) return
        userId = id
        if (session is SessionState.Loading) return
        pager.reset()
        _uiState.update { it.copy(isGuest = session is SessionState.Guest, errors = emptyMap(), confirmDiscard = null) }
        if (id != null) pager.start()
    }

    private companion object {
        const val FIRST_POLL_MS = 1_000L
        const val LONGEST_POLL_MS = 5_000L
        const val POLL_LIMIT_MS = 10 * 60 * 1000L
    }
}
