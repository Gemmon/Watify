package app.watify.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.tracks.Track
import app.watify.data.playlists.PlaylistVisibility
import app.watify.data.users.UserNames
import app.watify.player.queue.removeAt
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.checkPlaylistTitle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaylistUiState(
    val isLoading: Boolean = true,
    val playlist: Playlist? = null,
    /** The tracks the viewer may see, in order. */
    val entries: List<PlaylistEntry> = emptyList(),
    /** Empty while it is not known. */
    val ownerName: String = "",
    val notFound: Boolean = false,
    /** Why the playlist could not be loaded, unless it does not exist. */
    val error: String? = null,
    val isRefreshing: Boolean = false,
    val isOwner: Boolean = false,
    /** An entry is being added, moved or removed, or the list is read again after that (Y2). */
    val isBusy: Boolean = false,
    val entriesError: String? = null,
    val isEditing: Boolean = false,
    val titleDraft: String = "",
    val visibilityDraft: PlaylistVisibility = PlaylistVisibility.Public,
    val titleError: String? = null,
    val saveError: String? = null,
    val isSaving: Boolean = false,
    val confirmDelete: Boolean = false,
    val isDeleting: Boolean = false,
    val deleteError: String? = null,
    /** The "Add tracks" panel is open. */
    val isAddingTracks: Boolean = false,
) {
    /** The owner, unless a moderator took the playlist down (Y5). */
    val canEdit: Boolean get() = isOwner && playlist?.isRemoved == false

    /** No other change to the entries is under way (Y2). */
    val canChangeEntries: Boolean get() = canEdit && !isBusy && !isLoading && !isRefreshing
}

sealed interface PlaylistEffect {
    data class Deleted(val title: String) : PlaylistEffect
}

/** One playlist: rules Y in docs/mobile/android-contract.md. */
class PlaylistViewModel(
    private val playlistId: String,
    private val playlists: PlaylistsRepository,
    private val names: UserNames,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    /** Right after creating: the "Add tracks" panel opens by itself. */
    startAdding: Boolean = false,
) : ViewModel() {
    private val _uiState = MutableStateFlow(PlaylistUiState(isAddingTracks = startAdding))
    val uiState: StateFlow<PlaylistUiState> = _uiState.asStateFlow()

    private val _effects = Channel<PlaylistEffect>(Channel.BUFFERED)
    val effects: Flow<PlaylistEffect> = _effects.receiveAsFlow()

    private var sessionKnown = false
    private var viewerId: String? = null

    init {
        viewModelScope.launch {
            account.session.collect { session ->
                if (session is SessionState.Loading) return@collect
                val id = (session as? SessionState.LoggedIn)?.user?.id
                val changed = sessionKnown && id != viewerId
                sessionKnown = true
                viewerId = id
                _uiState.update { it.withOwner() }
                // Another viewer may see other tracks.
                if (changed) refresh()
            }
        }
        load()
    }

    // --- Loading ---

    fun retry() {
        val s = _uiState.value
        if (s.error == null || s.isLoading) return
        load()
    }

    fun refresh() {
        val s = _uiState.value
        if (s.isLoading || s.isRefreshing || s.isBusy || s.playlist == null) return
        _uiState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch {
            val failure = read()
            _uiState.update {
                it.copy(
                    isRefreshing = false,
                    notFound = failure.isNotFound(),
                    entriesError = failure?.takeUnless { f -> f.isNotFound() }?.let(translator::translate),
                )
            }
        }
    }

    private fun load() {
        _uiState.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            val failure = read()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    notFound = failure.isNotFound(),
                    error = failure?.takeUnless { f -> f.isNotFound() }?.let(translator::translate),
                )
            }
        }
    }

    /** Reads the playlist and all its entries; null when both worked. */
    private suspend fun read(): ApiFailure? {
        val playlist = when (val result = playlists.get(playlistId)) {
            is ApiResult.Failure -> return result.failure
            is ApiResult.Success -> result.value
        }
        val entries = when (val result = playlists.entries(playlistId)) {
            is ApiResult.Failure -> return result.failure
            is ApiResult.Success -> result.value
        }
        val ownerName = names.resolve(listOf(playlist.ownerId))[playlist.ownerId].orEmpty()
        _uiState.update { it.copy(playlist = playlist, entries = entries, ownerName = ownerName).withOwner() }
        return null
    }

    // --- Entries ---

    /** Y3: swaps with the neighbour above. [position] is the one the API gave. */
    fun moveUp(position: Int) = move(position, -1)
    fun moveDown(position: Int) = move(position, +1)

    private fun move(position: Int, step: Int) {
        val entries = _uiState.value.entries
        val index = entries.indexOfFirst { it.position == position }
        val neighbour = entries.getOrNull(index + step)
        if (index < 0 || neighbour == null) return
        changeEntries { playlists.move(playlistId, from = position, to = neighbour.position) }
    }

    /**
     * A dragged row (D-087): the entry at API position [from] takes the place of the one at [to],
     * and those between shift by one. The new order shows at once; the list is read again after.
     */
    fun moveTo(from: Int, to: Int) {
        val s = _uiState.value
        val fromIndex = s.entries.indexOfFirst { it.position == from }
        val toIndex = s.entries.indexOfFirst { it.position == to }
        if (from == to || fromIndex < 0 || toIndex < 0 || !s.canChangeEntries) return
        val moved = s.entries.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        _uiState.update { it.copy(entries = moved) }
        changeEntries { playlists.move(playlistId, from = from, to = to) }
    }

    fun remove(position: Int) {
        if (_uiState.value.entries.none { it.position == position }) return
        changeEntries { playlists.removeAt(playlistId, position) }
    }

    /** Runs one change and reads the list again, also after a failure: the positions may have moved. */
    private fun changeEntries(change: suspend () -> ApiResult<Unit>) {
        if (!_uiState.value.canChangeEntries) return
        _uiState.update { it.copy(isBusy = true, entriesError = null) }
        viewModelScope.launch {
            val failure = (change() as? ApiResult.Failure)?.failure ?: read().takeUnless { it.isNotFound() }
            if (failure != null) read()
            _uiState.update { it.copy(isBusy = false, entriesError = failure?.let(translator::translate)) }
        }
    }

    /** The panel added a track. */
    fun onTrackAdded() {
        val s = _uiState.value
        if (s.playlist == null || s.isBusy) return
        _uiState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            val failure = read()
            _uiState.update { it.copy(isBusy = false, entriesError = failure?.let(translator::translate)) }
        }
    }

    // --- Editing ---

    fun startEdit() {
        val s = _uiState.value
        val playlist = s.playlist ?: return
        if (!s.canEdit || s.isEditing) return
        _uiState.update {
            it.copy(
                isEditing = true,
                titleDraft = playlist.title,
                visibilityDraft = playlist.visibility,
                titleError = null,
                saveError = null,
            )
        }
    }

    fun cancelEdit() {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(isEditing = false, titleError = null, saveError = null) }
    }

    fun onTitleChange(text: String) = _uiState.update { it.copy(titleDraft = text, titleError = null, saveError = null) }

    fun onVisibilityChange(v: PlaylistVisibility) = _uiState.update { it.copy(visibilityDraft = v, saveError = null) }

    fun save() {
        val s = _uiState.value
        if (!s.isEditing || s.isSaving) return
        val playlist = s.playlist ?: return
        val checked = when (val check = checkPlaylistTitle(s.titleDraft)) {
            is FieldCheck.Invalid -> {
                _uiState.update { it.copy(titleError = check.message.resolve(translator)) }
                return
            }
            is FieldCheck.Ok -> check.value
        }
        val title = checked.takeIf { it != playlist.title }
        val visibility = s.visibilityDraft.takeIf { it != playlist.visibility }
        if (title == null && visibility == null) {
            cancelEdit()
            return
        }
        _uiState.update { it.copy(isSaving = true, titleError = null, saveError = null) }
        viewModelScope.launch {
            when (val result = playlists.update(playlistId, title, visibility)) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(playlist = result.value, isEditing = false, isSaving = false).withOwner()
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSaving = false, saveError = translator.translate(result.failure))
                }
            }
        }
    }

    // --- Deleting ---

    fun requestDelete() {
        val s = _uiState.value
        if (!s.canEdit || s.isDeleting) return
        _uiState.update { it.copy(confirmDelete = true, deleteError = null) }
    }

    fun cancelDelete() = _uiState.update { it.copy(confirmDelete = false) }

    fun confirmDelete() {
        val s = _uiState.value
        if (!s.confirmDelete || s.isDeleting) return
        val playlist = s.playlist ?: return
        _uiState.update { it.copy(confirmDelete = false, isDeleting = true, deleteError = null) }
        viewModelScope.launch {
            val failure = (playlists.delete(playlistId) as? ApiResult.Failure)?.failure
            if (failure == null || failure.isNotFound()) {
                // Stays "deleting": the screen is about to go away.
                _effects.trySend(PlaylistEffect.Deleted(playlist.title))
            } else {
                _uiState.update { it.copy(isDeleting = false, deleteError = translator.translate(failure)) }
            }
        }
    }

    // --- The "Add tracks" panel ---

    fun openAddTracks() {
        if (_uiState.value.canEdit) _uiState.update { it.copy(isAddingTracks = true) }
    }

    fun closeAddTracks() = _uiState.update { it.copy(isAddingTracks = false) }

    private fun PlaylistUiState.withOwner(): PlaylistUiState {
        val next = copy(isOwner = playlist != null && playlist.ownerId == viewerId)
        if (playlist == null || next.canEdit) return next
        return next.copy(isEditing = false, isAddingTracks = false, confirmDelete = false)
    }

    private fun ApiFailure?.isNotFound(): Boolean = (this as? ApiFailure.Http)?.status == 404
}

/** What the rest of the app learns when a track lands in a playlist. */
typealias OnPlaylistAdd = (playlistId: String, track: Track) -> Unit
