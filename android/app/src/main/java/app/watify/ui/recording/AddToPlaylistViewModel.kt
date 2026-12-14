package app.watify.ui.recording

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistSummary
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.recordings.Visibility
import app.watify.ui.common.FieldCheck
import app.watify.ui.common.checkPlaylistName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Wiersz arkusza: playlista ([PlaylistSummary.containsItemId] != null ⇔ nagranie w niej jest) i trwająca zmiana. */
data class PlaylistChoice(val playlist: PlaylistSummary, val isPending: Boolean = false) {
    /** Stan pola wyboru; w trakcie zmiany — stan docelowy (optymistycznie). AP18. */
    val checked: Boolean
        get() = if (isPending) playlist.containsItemId == null else playlist.containsItemId != null
}

data class AddToPlaylistUiState(
    /** Sesja LoggedIn — tylko wtedy ekran pokazuje przycisk „Dodaj do playlisty”. */
    val isAvailable: Boolean = false,
    val isOpen: Boolean = false,
    val isLoading: Boolean = false,
    /** Błąd pobrania listy. */
    val error: String? = null,
    val rows: List<PlaylistChoice> = emptyList(),
    /** total > liczba pobranych (limit 100) — dopisek „Pokazano N najnowszych playlist…”. */
    val truncated: Boolean = false,
    /** Błąd zaznaczenia / odznaczenia / dodania do nowej playlisty. */
    val actionError: String? = null,
    val newName: String = "",
    val newNameError: String? = null,
    /** Błąd z API przy tworzeniu playlisty. */
    val createError: String? = null,
    val isCreating: Boolean = false,
)

/** API przyjmuje najwyżej 100 elementów na stronę — więcej playlist arkusz nie pokazuje (jak web). */
private const val SHEET_LIST_LIMIT = 100

/** Arkusz „Dodaj do playlisty” na ekranie nagrania — AP w docs/mobile-spec.md. */
class AddToPlaylistViewModel(
    private val recordingId: String,
    private val playlists: PlaylistsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
    /** AQ3–AQ5: nagranie dodane do playlisty (kolejka z tej playlisty dostaje je na koniec). */
    private val onAdded: (playlistId: String, entry: PlaylistEntry) -> Unit = { _, _ -> },
) : ViewModel() {
    private val _uiState = MutableStateFlow(AddToPlaylistUiState(isAvailable = currentUserId() != null))
    val uiState: StateFlow<AddToPlaylistUiState> = _uiState.asStateFlow()

    /**
     * Numer „otwarcia” arkusza: każde open() / close() / zmiana użytkownika go zwiększa, a odpowiedzi
     * starszych żądań (lista, zaznaczenia, tworzenie) nic już nie zmieniają — ich wiersze są nieaktualne.
     */
    private var generation = 0

    /** Użytkownik, dla którego arkusz jest otwarty (null — zamknięty). */
    private var openedFor: String? = null

    init {
        viewModelScope.launch {
            account.session.collect { session ->
                val userId = (session as? SessionState.LoggedIn)?.user?.id
                _uiState.update { it.copy(isAvailable = userId != null) } // AP1
                // AP17: koniec sesji zamyka arkusz.
                // LUKA: spec nie mówi o zmianie zalogowanego użytkownika przy otwartym arkuszu
                // (LoggedIn(JAN) → LoggedIn(BOB)) — lista należy do poprzedniego, więc też zamykamy.
                if (openedFor != null && userId != openedFor) closeSheet()
            }
        }
    }

    /** AP2–AP3, AP5: każde otwarcie pobiera listę od nowa. */
    fun open() {
        val userId = currentUserId() ?: return // AP3
        // LUKA: open() przy już otwartym arkuszu — spec milczy; ignorujemy (bez drugiego żądania).
        if (_uiState.value.isOpen) return
        openedFor = userId
        generation++
        _uiState.update {
            it.copy(
                isOpen = true, isLoading = true, error = null, actionError = null,
                rows = emptyList(), truncated = false,
                newName = "", newNameError = null, createError = null, isCreating = false,
            )
        }
        loadList(userId)
    }

    /** AP5. */
    fun close() {
        if (!_uiState.value.isOpen) return
        closeSheet()
    }

    /** AP4: tylko po błędzie listy. */
    fun retry() {
        val s = _uiState.value
        val userId = openedFor
        if (!s.isOpen || s.error == null || s.isLoading || userId == null) return
        _uiState.update { it.copy(isLoading = true, error = null) }
        loadList(userId)
    }

    /** AP6–AP10: zmiana optymistyczna (pole pokazuje stan docelowy), po odpowiedzi stan z serwera albo cofnięcie. */
    fun toggle(playlistId: String) {
        val s = _uiState.value
        if (!s.isAvailable || !s.isOpen) return
        val row = s.rows.firstOrNull { it.playlist.id == playlistId } ?: return // AP10
        if (row.isPending) return // AP10
        val gen = generation
        patch(playlistId) { it.copy(isPending = true) }
        _uiState.update { it.copy(actionError = null) }
        val itemId = row.playlist.containsItemId
        viewModelScope.launch {
            if (itemId == null) {
                val result = playlists.addItem(playlistId, recordingId)
                // AQ3: wpis jest już na serwerze — kolejka dowiaduje się także po zamknięciu arkusza.
                if (result is ApiResult.Success) onAdded(playlistId, result.value)
                if (gen != generation) return@launch
                when (result) {
                    is ApiResult.Success -> patch(playlistId) { // AP6
                        PlaylistChoice(
                            it.playlist.copy(containsItemId = result.value.id, itemCount = it.playlist.itemCount + 1),
                            isPending = false,
                        )
                    }
                    is ApiResult.Failure -> { // AP7
                        patch(playlistId) { it.copy(isPending = false) }
                        _uiState.update { it.copy(actionError = translator.translate(result.failure)) }
                    }
                }
            } else {
                val result = playlists.removeItem(playlistId, itemId)
                if (gen != generation) return@launch
                val gone = result is ApiResult.Success ||
                    (result is ApiResult.Failure && result.failure.let { it is ApiFailure.Http && it.status == 404 })
                if (gone) { // AP8: 404 = wpisu już nie ma
                    patch(playlistId) {
                        PlaylistChoice(
                            it.playlist.copy(containsItemId = null, itemCount = (it.playlist.itemCount - 1).coerceAtLeast(0)),
                            isPending = false,
                        )
                    }
                } else { // AP9
                    patch(playlistId) { it.copy(isPending = false) }
                    val failure = (result as ApiResult.Failure).failure
                    _uiState.update { it.copy(actionError = translator.translate(failure)) }
                }
            }
        }
    }

    /** AP11. */
    fun onNewNameChange(text: String) {
        _uiState.update { it.copy(newName = text, newNameError = null, createError = null) }
    }

    /** AP12–AP16: nowa playlista (publiczna) i od razu dodanie do niej nagrania. */
    fun createAndAdd() {
        val s = _uiState.value
        if (s.isCreating || !s.isAvailable) return // AP16
        val name = when (val check = checkPlaylistName(s.newName)) {
            is FieldCheck.Invalid -> {
                _uiState.update { it.copy(newNameError = check.message) } // AP12
                return
            }
            is FieldCheck.Ok -> check.value
        }
        val gen = generation
        _uiState.update { it.copy(isCreating = true, newNameError = null, createError = null) }
        viewModelScope.launch {
            val created = playlists.create(name, null, Visibility.Public)
            if (gen != generation) return@launch
            val summary = when (created) {
                is ApiResult.Failure -> { // AP14
                    _uiState.update { it.copy(isCreating = false, createError = translator.translate(created.failure)) }
                    return@launch
                }
                is ApiResult.Success -> created.value
            }
            val added = playlists.addItem(summary.id, recordingId)
            if (added is ApiResult.Success) onAdded(summary.id, added.value) // AQ5
            if (gen != generation) return@launch
            // Lista jest od najnowszych — nowa playlista trafia na początek (jak web).
            when (added) {
                is ApiResult.Success -> _uiState.update { // AP13
                    val row = PlaylistChoice(summary.copy(containsItemId = added.value.id, itemCount = summary.itemCount + 1))
                    it.copy(rows = listOf(row) + it.rows, newName = "", isCreating = false)
                }
                is ApiResult.Failure -> _uiState.update { // AP15
                    val row = PlaylistChoice(summary.copy(containsItemId = null))
                    it.copy(
                        rows = listOf(row) + it.rows,
                        newName = "",
                        isCreating = false,
                        actionError = "Utworzono playlistę, ale nie dodano nagrania: " + translator.translate(added.failure),
                    )
                }
            }
        }
    }

    private fun loadList(userId: String) {
        val gen = generation
        viewModelScope.launch {
            val result = playlists.listForUser(userId, SHEET_LIST_LIMIT, 0, recordingId)
            if (gen != generation) return@launch
            when (result) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = null,
                        rows = result.value.items.map { p -> PlaylistChoice(p) },
                        truncated = result.value.total > result.value.items.size,
                    )
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isLoading = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun closeSheet() {
        openedFor = null
        generation++
        _uiState.update {
            it.copy(
                isOpen = false, isLoading = false, isCreating = false,
                newName = "", newNameError = null, createError = null, actionError = null,
                rows = it.rows.map { row -> row.copy(isPending = false) },
            )
        }
    }

    private fun patch(playlistId: String, change: (PlaylistChoice) -> PlaylistChoice) {
        _uiState.update { s ->
            s.copy(rows = s.rows.map { if (it.playlist.id == playlistId) change(it) else it })
        }
    }

    private fun currentUserId(): String? = (account.session.value as? SessionState.LoggedIn)?.user?.id
}
