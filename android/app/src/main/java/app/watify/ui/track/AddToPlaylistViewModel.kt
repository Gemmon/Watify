package app.watify.ui.track

import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.tracks.Track
import app.watify.data.tracks.TracksRepository
import app.watify.data.playlists.PlaylistVisibility
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import app.watify.ui.common.checkPlaylistTitle
import app.watify.ui.playlists.OnPlaylistAdd
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddToPlaylistUiState(
    /** Only for a signed-in user. */
    val isAvailable: Boolean = false,
    val isOpen: Boolean = false,
    val playlists: PagedState<Playlist> = PagedState(),
    /** Playlists this sheet has added the track to; the API cannot say which had it before. */
    val addedTo: Set<String> = emptySet(),
    val addingTo: String? = null,
    val addError: String? = null,
    val newTitle: String = "",
    val newTitleError: String? = null,
    val createError: String? = null,
    val isCreating: Boolean = false,
)

/** The "Add to playlist" sheet for one track. */
class AddToPlaylistViewModel(
    private val trackId: String,
    private val playlists: PlaylistsRepository,
    private val tracks: TracksRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    private val onAdded: OnPlaylistAdd = { _, _ -> },
) : ViewModel() {
    private val _uiState = MutableStateFlow(AddToPlaylistUiState(isAvailable = userId() != null))
    val uiState: StateFlow<AddToPlaylistUiState> = _uiState.asStateFlow()

    private val pager = Pager(
        viewModelScope, translator, key = Playlist::id,
        onChange = { list -> _uiState.update { it.copy(playlists = list) } },
    ) { cursor -> playlists.mine(cursor = cursor) }

    private var openedFor: String? = null

    init {
        viewModelScope.launch {
            account.session.collect {
                _uiState.update { it.copy(isAvailable = userId() != null) }
                // The list belongs to the user it was opened for.
                if (openedFor != null && userId() != openedFor) close()
            }
        }
    }

    fun open() {
        val user = userId() ?: return
        if (_uiState.value.isOpen) return
        openedFor = user
        _uiState.update { AddToPlaylistUiState(isAvailable = true, isOpen = true) }
        pager.reset()
        pager.start()
    }

    fun close() {
        openedFor = null
        _uiState.update { it.copy(isOpen = false) }
    }

    fun retry() = pager.retry()
    fun loadMore() = pager.loadMore()

    fun add(playlistId: String) {
        val s = _uiState.value
        if (!s.isOpen || s.addingTo != null || s.isCreating || playlistId in s.addedTo) return
        viewModelScope.launch { addTo(playlistId) }
    }

    fun onNewTitleChange(text: String) =
        _uiState.update { it.copy(newTitle = text, newTitleError = null, createError = null) }

    /** A new public playlist with this track in it. */
    fun createAndAdd() {
        val s = _uiState.value
        if (!s.isOpen || s.isCreating || s.addingTo != null) return
        val title = when (val check = checkPlaylistTitle(s.newTitle)) {
            is FieldCheck.Invalid -> {
                _uiState.update { it.copy(newTitleError = check.message.resolve(translator)) }
                return
            }
            is FieldCheck.Ok -> check.value
        }
        _uiState.update { it.copy(isCreating = true, newTitleError = null, createError = null) }
        viewModelScope.launch {
            when (val created = playlists.create(title, PlaylistVisibility.Public)) {
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isCreating = false, createError = translator.translate(created.failure))
                }
                is ApiResult.Success -> {
                    pager.edit { listOf(created.value) + it }
                    _uiState.update { it.copy(isCreating = false, newTitle = "") }
                    addTo(created.value.id)
                }
            }
        }
    }

    private suspend fun addTo(playlistId: String) {
        _uiState.update { it.copy(addingTo = playlistId, addError = null) }
        when (val result = playlists.addTrack(playlistId, trackId)) {
            is ApiResult.Success -> {
                pager.edit { list -> list.map { if (it.id == playlistId) it.copy(trackCount = it.trackCount + 1) else it } }
                _uiState.update { it.copy(addingTo = null, addedTo = it.addedTo + playlistId) }
                // The queue needs the track itself; without it the playlist is right and only the queue lags.
                (tracks.get(trackId) as? ApiResult.Success<Track>)?.let { onAdded(playlistId, it.value) }
            }
            is ApiResult.Failure -> _uiState.update {
                it.copy(addingTo = null, addError = translator.translate(result.failure))
            }
        }
    }

    private fun userId(): String? = (account.session.value as? SessionState.LoggedIn)?.user?.id
}
