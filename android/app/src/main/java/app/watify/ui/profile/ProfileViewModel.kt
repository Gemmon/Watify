package app.watify.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.session.User
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.safety.SafetyRepository
import app.watify.data.tracks.Track
import app.watify.data.users.UserProfile
import app.watify.data.users.UsersRepository
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    val isLoading: Boolean = true,
    val profile: UserProfile? = null,
    val notFound: Boolean = false,
    val error: String? = null,
    val isOwn: Boolean = false,
    /** The picture of the own profile; the API gives nobody else's. */
    val avatarUrl: String? = null,
    val tracks: PagedState<Track> = PagedState(isLoading = true),
    val playlists: PagedState<Playlist> = PagedState(isLoading = true),
    /** Following, unfollowing or blocking is on its way. */
    val isBusy: Boolean = false,
    /** Why the last of them failed. */
    val actionError: String? = null,
    val confirmBlock: Boolean = false,
)

sealed interface ProfileEffect {
    data object RequireLogin : ProfileEffect

    /** C4: the screen of a blocked user closes. */
    data object Blocked : ProfileEffect
}

class ProfileViewModel(
    private val userId: String,
    private val users: UsersRepository,
    private val playlists: PlaylistsRepository,
    private val safety: SafetyRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ProfileUiState(isOwn = viewerId() == userId))
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    private val _effects = Channel<ProfileEffect>(Channel.BUFFERED)
    val effects: Flow<ProfileEffect> = _effects.receiveAsFlow()

    private val tracksPager = Pager(
        viewModelScope, translator, key = Track::id,
        onChange = { list -> _uiState.update { it.copy(tracks = list) } },
    ) { cursor -> users.tracks(userId, cursor = cursor) }

    private val playlistsPager = Pager(
        viewModelScope, translator, key = Playlist::id,
        onChange = { list -> _uiState.update { it.copy(playlists = list) } },
    ) { cursor -> playlists.ofUser(userId, cursor = cursor) }

    private var profileJob: Job? = null
    private var sessionKnown = false
    private var lastViewer: String? = null
    private var wasResumed = false

    init {
        loadProfile()
        tracksPager.start()
        playlistsPager.start()
        viewModelScope.launch { account.session.collect(::onSession) }
    }

    fun refresh() {
        loadProfile()
        tracksPager.refresh()
        playlistsPager.refresh()
    }

    /** Coming back to the own profile may follow a change made on another screen, so it is read again. */
    fun onResume() {
        if (wasResumed && _uiState.value.isOwn) refresh()
        wasResumed = true
    }

    /** After a failure of the profile itself. */
    fun retry() {
        loadProfile()
        if (_uiState.value.tracks.error != null) tracksPager.retry()
        if (_uiState.value.playlists.error != null) playlistsPager.retry()
    }

    fun retryTracks() = tracksPager.retry()
    fun loadMoreTracks() = tracksPager.loadMore()
    fun retryPlaylists() = playlistsPager.retry()
    fun loadMorePlaylists() = playlistsPager.loadMore()

    private fun viewer(): User? = (account.session.value as? SessionState.LoggedIn)?.user

    private fun viewerId(): String? = viewer()?.id

    private fun onSession(session: SessionState) {
        val isOwn = viewerId() == userId
        _uiState.update { it.copy(isOwn = isOwn, avatarUrl = viewer()?.avatarUrl.takeIf { isOwn }) }
        if (session is SessionState.Loading) return
        val changed = sessionKnown && viewerId() != lastViewer
        sessionKnown = true
        lastViewer = viewerId()
        // The owner sees private tracks and playlists too, and "followed" depends on the viewer.
        if (changed) refresh()
    }

    private fun loadProfile() {
        profileJob?.cancel()
        _uiState.update { it.copy(isLoading = it.profile == null, error = null) }
        profileJob = viewModelScope.launch {
            when (val result = users.profile(userId)) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(isLoading = false, profile = result.value, notFound = false)
                }
                is ApiResult.Failure -> _uiState.update {
                    if ((result.failure as? ApiFailure.Http)?.status == 404) {
                        it.copy(isLoading = false, profile = null, notFound = true)
                    } else {
                        it.copy(isLoading = false, error = translator.translate(result.failure))
                    }
                }
            }
        }
    }

    fun toggleFollow() {
        val s = _uiState.value
        val profile = s.profile ?: return
        if (s.isBusy || s.isOwn) return
        if (viewerId() == null) {
            _effects.trySend(ProfileEffect.RequireLogin)
            return
        }
        val follow = !profile.followedByMe
        _uiState.update { it.copy(isBusy = true, actionError = null) }
        viewModelScope.launch {
            val result = users.setFollowed(userId, follow)
            _uiState.update { state ->
                when (result) {
                    is ApiResult.Success -> state.copy(
                        isBusy = false,
                        profile = state.profile?.withFollow(follow),
                    )
                    is ApiResult.Failure -> state.copy(isBusy = false, actionError = translator.translate(result.failure))
                }
            }
        }
    }

    private fun UserProfile.withFollow(follow: Boolean): UserProfile =
        if (follow == followedByMe) this
        else copy(followedByMe = follow, followers = (followers + if (follow) 1 else -1).coerceAtLeast(0))

    fun requestBlock() {
        if (viewerId() != null && !_uiState.value.isOwn) _uiState.update { it.copy(confirmBlock = true, actionError = null) }
    }

    fun cancelBlock() = _uiState.update { it.copy(confirmBlock = false) }

    fun confirmBlock() {
        val s = _uiState.value
        if (!s.confirmBlock || s.isBusy) return
        _uiState.update { it.copy(confirmBlock = false, isBusy = true) }
        viewModelScope.launch {
            when (val result = safety.block(userId)) {
                // Stays busy: the screen is about to go away.
                is ApiResult.Success -> _effects.trySend(ProfileEffect.Blocked)
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isBusy = false, actionError = translator.translate(result.failure))
                }
            }
        }
    }
}
