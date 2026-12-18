package app.watify.ui.social

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.social.LikesRepository
import app.watify.ui.common.SocialEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LikeUiState(
    val liked: Boolean = false,
    /** False while the liked tracks are not known yet, or a change is on its way. */
    val isEnabled: Boolean = false,
    /** The track's like count with the user's own change in it; null until the track is read (D-084). */
    val likes: Int? = null,
    val error: String? = null,
)

/** The heart of one track: T2 and T3 in docs/mobile/android-contract.md. */
class LikeViewModel(
    trackId: String,
    private val likes: LikesRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private data class Change(val isPending: Boolean = false, val error: String? = null)

    private val change = MutableStateFlow(Change())

    /** The track; the mini player's heart follows the current one (D-086). */
    private val track = MutableStateFlow(trackId)

    /** The count the server gave, and whether the heart was on when it did; null until known. */
    private data class Read(val count: Int, val likedWhenRead: Boolean? = null)

    private val read = MutableStateFlow<Read?>(null)

    val uiState: StateFlow<LikeUiState> = combine(track, likes.likedIds, account.session, change, read) { trackId, ids, session, change, read ->
        val signedIn = session is SessionState.LoggedIn
        val liked = signedIn && ids != null && trackId in ids
        LikeUiState(
            liked = liked,
            likes = read?.let { adjustedLikes(it.count, it.likedWhenRead ?: liked, liked) },
            // A guest may tap: it leads to the login screen.
            isEnabled = !change.isPending && (session is SessionState.Guest || (signedIn && ids != null)),
            error = change.error,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LikeUiState())

    private val _effects = Channel<SocialEffect>(Channel.BUFFERED)
    val effects: Flow<SocialEffect> = _effects.receiveAsFlow()

    init {
        // The heart is first known after the count was read: it tells whether the count has the user's like.
        viewModelScope.launch {
            uiState.collect { state ->
                val pending = read.value
                if (pending != null && pending.likedWhenRead == null && (state.isEnabled || state.liked)) {
                    read.compareAndSet(pending, pending.copy(likedWhenRead = state.liked))
                }
            }
        }
        viewModelScope.launch {
            account.session.collectLatest { if (it is SessionState.LoggedIn) likes.ensureLoaded() }
        }
    }

    /** Another track: a change on its way still lands on the one it was made for. */
    fun setTrack(trackId: String) {
        if (track.value == trackId) return
        track.value = trackId
        change.value = Change()
        read.value = null
    }

    /** The like count the server gave for the track; a later one replaces it, and the user's change with it. */
    fun onLikesRead(count: Int) {
        if (read.value?.count != count) read.value = Read(count)
    }

    fun toggle() {
        if (account.session.value is SessionState.Guest) {
            _effects.trySend(SocialEffect.RequireLogin)
            return
        }
        val s = uiState.value
        if (!s.isEnabled) return
        val id = track.value
        change.value = Change(isPending = true)
        viewModelScope.launch {
            val result = likes.setLiked(id, !s.liked)
            change.value = Change(error = (result as? ApiResult.Failure)?.let { translator.translate(it.failure) })
        }
    }

    fun onErrorShown() = change.update { it.copy(error = null) }
}

/**
 * The count of [readCount] likes, read while the heart was [likedWhenRead], now that it is [liked]: the
 * user's own like or unlike is in it at once, and out again when it is put back (T3).
 */
internal fun adjustedLikes(readCount: Int, likedWhenRead: Boolean, liked: Boolean): Int =
    (readCount + (if (liked) 1 else 0) - (if (likedWhenRead) 1 else 0)).coerceAtLeast(0)
