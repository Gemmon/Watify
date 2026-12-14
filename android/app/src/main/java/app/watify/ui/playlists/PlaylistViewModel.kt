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
import app.watify.data.recordings.Visibility
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.canDeletePlaylist
import app.watify.ui.common.canEditPlaylist
import app.watify.ui.common.checkPlaylistDescription
import app.watify.ui.common.checkPlaylistName
import app.watify.ui.common.moveItem
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaylistUiState(
    /** Pierwsze ładowanie / retry(). */
    val isLoading: Boolean = true,
    val playlist: Playlist? = null,
    val notFound: Boolean = false,
    /** Błąd ładowania (poza 404). */
    val error: String? = null,
    /** refresh() (pull-to-refresh). */
    val isRefreshing: Boolean = false,
    /** canEditPlaylist(zalogowany, ownerId). */
    val canEdit: Boolean = false,
    /** canDeletePlaylist(zalogowany, ownerId). */
    val canDelete: Boolean = false,
    /** Trwa operacja na wpisach (kolejność, usunięcie wpisu, odświeżenie po 409/404). */
    val isBusy: Boolean = false,
    val itemsError: String? = null,
    // Edycja w miejscu (nazwa, opis, widoczność).
    val isEditing: Boolean = false,
    val nameDraft: String = "",
    val descriptionDraft: String = "",
    val visibilityDraft: Visibility = Visibility.Public,
    val nameError: String? = null,
    val descriptionError: String? = null,
    val saveError: String? = null,
    val isSaving: Boolean = false,
    // Usuwanie playlisty.
    val confirmDelete: Boolean = false,
    val isDeleting: Boolean = false,
    val deleteError: String? = null,
    /** Panel „Dodaj nagrania” otwarty (ekran pokazuje go tylko przy canEdit). */
    val isAddingRecordings: Boolean = false,
)

sealed interface PlaylistEffect {
    /** [byOwner] = usuwający jest właścicielem (inaczej administrator). */
    data class Deleted(val name: String, val byOwner: Boolean) : PlaylistEffect
}

/** Ekran playlisty — PV, PO, PE, PD w docs/mobile-spec.md. */
class PlaylistViewModel(
    private val playlistId: String,
    private val playlists: PlaylistsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    /** Prosto po utworzeniu playlisty — panel „Dodaj nagrania” od razu otwarty. */
    startAdding: Boolean = false,
) : ViewModel() {
    private val _uiState = MutableStateFlow(PlaylistUiState(isAddingRecordings = startAdding)) // PV8
    val uiState: StateFlow<PlaylistUiState> = _uiState.asStateFlow()

    private val _effects = Channel<PlaylistEffect>(Channel.BUFFERED)
    val effects: Flow<PlaylistEffect> = _effects.receiveAsFlow()

    init {
        // PV6: uprawnienia przeliczane przy każdej zmianie sesji.
        viewModelScope.launch {
            account.session.collect { session -> _uiState.update { it.withPermissions(session) } }
        }
        load() // PV1
    }

    // --- Ładowanie ---

    fun retry() {
        val s = _uiState.value
        if (s.error == null || s.isLoading) return // PV4
        load()
    }

    fun refresh() {
        val s = _uiState.value
        // PV5; bez wczytanej playlisty (404, błąd) odświeżanie nie ma czego odświeżać — od tego retry().
        if (s.isLoading || s.isRefreshing || s.isBusy || s.playlist == null) return
        _uiState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch {
            when (val result = playlists.get(playlistId)) {
                is ApiResult.Success -> _uiState.update {
                    // LUKA: spec nie mówi, czy udane odświeżenie czyści itemsError — czyścimy (świeże dane).
                    it.copy(playlist = result.value, isRefreshing = false, itemsError = null)
                        .withPermissions(account.session.value)
                }
                is ApiResult.Failure -> _uiState.update {
                    if (result.failure.isNotFound()) {
                        it.copy(isRefreshing = false, notFound = true)
                    } else {
                        it.copy(isRefreshing = false, itemsError = translator.translate(result.failure))
                    }
                }
            }
        }
    }

    private fun load() {
        _uiState.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            when (val result = playlists.get(playlistId)) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(playlist = result.value, isLoading = false, notFound = false, error = null)
                        .withPermissions(account.session.value) // PV2, PV6
                }
                is ApiResult.Failure -> _uiState.update {
                    if (result.failure.isNotFound()) {
                        it.copy(isLoading = false, notFound = true, error = null) // PV3
                    } else {
                        it.copy(isLoading = false, error = translator.translate(result.failure)) // PV4
                    }
                }
            }
        }
    }

    // --- Wpisy ---

    fun moveUp(itemId: String) = move(itemId, -1)

    fun moveDown(itemId: String) = move(itemId, +1)

    private fun move(itemId: String, delta: Int) {
        val s = _uiState.value
        if (!s.canItemsChange()) return // PO3
        val playlist = s.playlist ?: return
        val from = playlist.items.indexOfFirst { it.id == itemId }
        val to = from + delta
        if (from < 0 || to < 0 || to > playlist.items.lastIndex) return // PO3: nieznane id, brzegi
        val previous = playlist.items
        val moved = moveItem(previous, from, to)
        // PO1: od razu nowa kolejność.
        _uiState.update { it.copy(playlist = playlist.copy(items = moved), isBusy = true, itemsError = null) }
        viewModelScope.launch {
            when (val result = playlists.reorder(playlistId, moved.map { it.id })) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(playlist = result.value, isBusy = false).withPermissions(account.session.value)
                }
                is ApiResult.Failure -> {
                    // PO4, PO5: przywrócona poprzednia kolejność.
                    _uiState.update {
                        it.copy(
                            playlist = it.playlist?.restoreOrder(previous),
                            itemsError = translator.translate(result.failure),
                        )
                    }
                    if (result.failure.isConflict()) reloadAfterItemsError() // PO5
                    _uiState.update { it.copy(isBusy = false) }
                }
            }
        }
    }

    fun removeItem(itemId: String) {
        val s = _uiState.value
        if (!s.canItemsChange()) return // PV13
        val playlist = s.playlist ?: return
        if (playlist.items.none { it.id == itemId }) return // PV13
        _uiState.update { it.copy(isBusy = true, itemsError = null) }
        viewModelScope.launch {
            when (val result = playlists.removeItem(playlistId, itemId)) {
                is ApiResult.Success -> _uiState.update { state ->
                    val current = state.playlist
                    state.copy(
                        playlist = current?.copy(
                            items = current.items.filter { it.id != itemId },
                            itemCount = (current.itemCount - 1).coerceAtLeast(0),
                        ),
                        isBusy = false,
                    ) // PV10
                }
                is ApiResult.Failure -> {
                    _uiState.update { it.copy(itemsError = translator.translate(result.failure)) }
                    if (result.failure.isNotFound()) reloadAfterItemsError() // PV11
                    _uiState.update { it.copy(isBusy = false) } // PV12
                }
            }
        }
    }

    /**
     * Ponowne pobranie playlisty po 409 (kolejność) / 404 (wpis): sukces ją zastępuje, `itemsError`
     * zostaje; porażka — nic (zostaje bieżący stan).
     */
    private suspend fun reloadAfterItemsError() {
        // LUKA: spec nie mówi, co przy porażce tego pobrania (także 404 — playlistę usunięto); zostawiamy
        // bieżący stan z itemsError — użytkownik może odświeżyć ekran.
        val result = playlists.get(playlistId)
        if (result is ApiResult.Success) {
            _uiState.update { it.copy(playlist = result.value).withPermissions(account.session.value) }
        }
    }

    /** Kolejność [previous]; wpisy dodane w międzyczasie (panel „Dodaj nagrania”) zostają na końcu. */
    private fun Playlist.restoreOrder(previous: List<PlaylistEntry>): Playlist {
        val previousIds = previous.mapTo(HashSet()) { it.id }
        val currentIds = items.mapTo(HashSet()) { it.id }
        return copy(items = previous.filter { it.id in currentIds } + items.filter { it.id !in previousIds })
    }

    /** Wpisy można zmieniać: właściciel, nic innego nie trwa (PO3, PV13). */
    private fun PlaylistUiState.canItemsChange(): Boolean =
        // LUKA: spec wymienia tylko isBusy; blokujemy też w trakcie ładowania/odświeżania, bo jego
        // wynik nadpisałby właśnie zmienioną kolejność.
        canEdit && !isBusy && !isLoading && !isRefreshing

    /** Wpis dodany w panelu (AddRecordingsEffect.Added) — doklejany na końcu. */
    fun onRecordingAdded(entry: PlaylistEntry) {
        _uiState.update { state ->
            val playlist = state.playlist ?: return@update state // PV9
            if (playlist.items.any { it.id == entry.id }) return@update state
            state.copy(playlist = playlist.copy(items = playlist.items + entry, itemCount = playlist.itemCount + 1))
        }
    }

    // --- Edycja ---

    fun startEdit() {
        val s = _uiState.value
        val playlist = s.playlist ?: return
        if (!s.canEdit || s.isEditing) return // PE1
        _uiState.update {
            it.copy(
                isEditing = true,
                nameDraft = playlist.name,
                descriptionDraft = playlist.description ?: "",
                visibilityDraft = playlist.visibility,
                nameError = null,
                descriptionError = null,
                saveError = null,
            )
        }
    }

    fun cancelEdit() {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(isEditing = false, nameError = null, descriptionError = null, saveError = null) } // PE2
    }

    fun onNameChange(text: String) {
        _uiState.update { it.copy(nameDraft = text, nameError = null, saveError = null) } // PE3
    }

    fun onDescriptionChange(text: String) {
        _uiState.update { it.copy(descriptionDraft = text, descriptionError = null, saveError = null) } // PE3
    }

    fun onVisibilityChange(v: Visibility) {
        _uiState.update { it.copy(visibilityDraft = v, saveError = null) } // PE3
    }

    fun save() {
        val s = _uiState.value
        if (!s.isEditing || s.isSaving) return // PE9
        val playlist = s.playlist ?: return
        // PE4: oba pola sprawdzane naraz.
        val nameCheck = checkPlaylistName(s.nameDraft)
        val descriptionCheck = checkPlaylistDescription(s.descriptionDraft)
        if (nameCheck !is FieldCheck.Ok || descriptionCheck !is FieldCheck.Ok) {
            _uiState.update {
                it.copy(
                    nameError = (nameCheck as? FieldCheck.Invalid)?.message,
                    descriptionError = (descriptionCheck as? FieldCheck.Invalid)?.message,
                )
            }
            return
        }
        // Wysyłamy tylko zmienione pola (PE6, PE7); opis usunięty → "" (null = bez zmiany).
        val name = nameCheck.value.takeIf { it != playlist.name }
        val newDescription = descriptionCheck.value
        val description = if (newDescription == playlist.description) null else newDescription ?: ""
        val visibility = s.visibilityDraft.takeIf { it != playlist.visibility }
        if (name == null && description == null && visibility == null) {
            _uiState.update { it.copy(isEditing = false, nameError = null, descriptionError = null, saveError = null) } // PE5
            return
        }
        _uiState.update { it.copy(isSaving = true, nameError = null, descriptionError = null, saveError = null) }
        viewModelScope.launch {
            when (val result = playlists.update(playlistId, name, description, visibility)) {
                is ApiResult.Success -> _uiState.update { state ->
                    val updated = result.value
                    state.copy(
                        playlist = state.playlist?.copy(
                            name = updated.name,
                            description = updated.description,
                            visibility = updated.visibility,
                        ),
                        isEditing = false,
                        isSaving = false,
                    ) // PE6
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSaving = false, saveError = translator.translate(result.failure)) // PE8
                }
            }
        }
    }

    // --- Usuwanie ---

    fun requestDelete() {
        val s = _uiState.value
        if (!s.canDelete || s.isDeleting) return // PD1, PD7
        _uiState.update { it.copy(confirmDelete = true, deleteError = null) }
    }

    fun cancelDelete() {
        _uiState.update { it.copy(confirmDelete = false) } // PD2
    }

    fun confirmDelete() {
        val s = _uiState.value
        if (!s.confirmDelete || s.isDeleting) return // PD7
        val playlist = s.playlist ?: return
        val viewerId = (account.session.value as? SessionState.LoggedIn)?.user?.id
        val byOwner = viewerId != null && viewerId == playlist.ownerId // PD4
        _uiState.update { it.copy(confirmDelete = false, isDeleting = true, deleteError = null) }
        viewModelScope.launch {
            val result = playlists.delete(playlistId)
            if (result is ApiResult.Success || (result is ApiResult.Failure && result.failure.isNotFound())) {
                // PD3, PD5: isDeleting zostaje true — ekran zaraz znika.
                _effects.trySend(PlaylistEffect.Deleted(playlist.name, byOwner))
            } else {
                val failure = (result as ApiResult.Failure).failure
                _uiState.update { it.copy(isDeleting = false, deleteError = translator.translate(failure)) } // PD6
            }
        }
    }

    // --- Panel „Dodaj nagrania” ---

    fun openAddRecordings() {
        if (!_uiState.value.canEdit) return // PV8
        _uiState.update { it.copy(isAddingRecordings = true) }
    }

    fun closeAddRecordings() {
        _uiState.update { it.copy(isAddingRecordings = false) }
    }

    /**
     * PV6, PV7: uprawnienia dla bieżącej sesji i playlisty. Utrata `canEdit` zamyka edycję i panel,
     * utrata `canDelete` — okno potwierdzenia. Panel otwarty od startu (`startAdding`) zostaje, dopóki
     * uprawnienie nie zostanie odebrane (przed wczytaniem playlisty `canEdit` jeszcze nie było).
     */
    private fun PlaylistUiState.withPermissions(session: SessionState): PlaylistUiState {
        val viewer = (session as? SessionState.LoggedIn)?.user
        val owner = playlist?.ownerId
        val edit = owner != null && canEditPlaylist(viewer, owner)
        val delete = owner != null && canDeletePlaylist(viewer, owner)
        val lostEdit = canEdit && !edit
        return copy(
            canEdit = edit,
            canDelete = delete,
            isEditing = isEditing && edit,
            nameError = if (lostEdit) null else nameError,
            descriptionError = if (lostEdit) null else descriptionError,
            saveError = if (lostEdit) null else saveError,
            isAddingRecordings = isAddingRecordings && !lostEdit,
            confirmDelete = confirmDelete && delete,
        )
    }

    private fun ApiFailure.isNotFound(): Boolean = (this as? ApiFailure.Http)?.status == 404

    private fun ApiFailure.isConflict(): Boolean = (this as? ApiFailure.Http)?.status == 409
}
