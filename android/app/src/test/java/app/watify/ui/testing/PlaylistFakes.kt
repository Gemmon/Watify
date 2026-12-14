package app.watify.ui.testing

import app.watify.core.ApiResult
import app.watify.core.settings.SettingsStore
import app.watify.core.settings.ThemeChoice
import app.watify.data.account.User
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistPage
import app.watify.data.playlists.PlaylistSummary
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.recordings.Visibility
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Fałszywe repozytorium playlist — wzorzec jak [FakeRecordingsRepository]: rejestr wywołań
 * (osobne listy + wspólne [calls]) i kolejki odpowiedzi [Responses] (natychmiastowe albo wstrzymane).
 */
class FakePlaylistsRepository : PlaylistsRepository {
    data class ListCall(val userId: String, val limit: Int, val offset: Int, val contains: String?)
    data class CreateCall(val name: String, val description: String?, val visibility: Visibility)
    data class UpdateCall(val id: String, val name: String?, val description: String?, val visibility: Visibility?)

    /** Wszystkie wywołania w kolejności (np. `get(p1)`). */
    val calls = mutableListOf<String>()

    val listCalls = mutableListOf<ListCall>()
    val getCalls = mutableListOf<String>()
    val createCalls = mutableListOf<CreateCall>()
    val updateCalls = mutableListOf<UpdateCall>()
    val deleteCalls = mutableListOf<String>()
    /** (playlistId, recordingId). */
    val addItemCalls = mutableListOf<Pair<String, String>>()
    /** (playlistId, itemId). */
    val removeItemCalls = mutableListOf<Pair<String, String>>()
    /** (playlistId, itemIds). */
    val reorderCalls = mutableListOf<Pair<String, List<String>>>()

    val listResponses = Responses<ApiResult<PlaylistPage>>()
    val getResponses = Responses<ApiResult<Playlist>>()
    val createResponses = Responses<ApiResult<PlaylistSummary>>()
    val updateResponses = Responses<ApiResult<PlaylistSummary>>()
    val deleteResponses = Responses<ApiResult<Unit>>()
    val addItemResponses = Responses<ApiResult<PlaylistEntry>>()
    val removeItemResponses = Responses<ApiResult<Unit>>()
    val reorderResponses = Responses<ApiResult<Playlist>>()

    override suspend fun listForUser(userId: String, limit: Int, offset: Int, contains: String?): ApiResult<PlaylistPage> {
        listCalls += ListCall(userId, limit, offset, contains)
        calls += "listForUser($userId,$limit,$offset,$contains)"
        return listResponses.next()
    }

    override suspend fun get(id: String): ApiResult<Playlist> {
        getCalls += id
        calls += "get($id)"
        return getResponses.next()
    }

    override suspend fun create(name: String, description: String?, visibility: Visibility): ApiResult<PlaylistSummary> {
        createCalls += CreateCall(name, description, visibility)
        calls += "create($name,$description,$visibility)"
        return createResponses.next()
    }

    override suspend fun update(id: String, name: String?, description: String?, visibility: Visibility?): ApiResult<PlaylistSummary> {
        updateCalls += UpdateCall(id, name, description, visibility)
        calls += "update($id,$name,$description,$visibility)"
        return updateResponses.next()
    }

    override suspend fun delete(id: String): ApiResult<Unit> {
        deleteCalls += id
        calls += "delete($id)"
        return deleteResponses.next()
    }

    override suspend fun addItem(playlistId: String, recordingId: String): ApiResult<PlaylistEntry> {
        addItemCalls += playlistId to recordingId
        calls += "addItem($playlistId,$recordingId)"
        return addItemResponses.next()
    }

    override suspend fun removeItem(playlistId: String, itemId: String): ApiResult<Unit> {
        removeItemCalls += playlistId to itemId
        calls += "removeItem($playlistId,$itemId)"
        return removeItemResponses.next()
    }

    override suspend fun reorder(playlistId: String, itemIds: List<String>): ApiResult<Playlist> {
        reorderCalls += playlistId to itemIds
        calls += "reorder($playlistId,$itemIds)"
        return reorderResponses.next()
    }
}

/** Fałszywy magazyn ustawień: [load] zwraca [loadResult] (opcjonalnie czeka na [loadGate]). */
class FakeSettingsStore(var loadResult: ThemeChoice = ThemeChoice.System) : SettingsStore {
    override val theme = MutableStateFlow<ThemeChoice?>(null)
    var loadCount = 0
    var loadGate: CompletableDeferred<Unit>? = null
    val setThemeCalls = mutableListOf<ThemeChoice>()

    override suspend fun load(): ThemeChoice {
        loadCount++
        loadGate?.await()
        theme.value = loadResult
        return loadResult
    }

    override suspend fun setTheme(choice: ThemeChoice) {
        setThemeCalls += choice
        theme.value = choice
    }
}

/** `BOB` ze scenariuszy playlist (`u2`). */
val BOB = User(id = "u2", email = "bob@example.com", displayName = "Bob")

fun summary(
    id: String,
    ownerId: String = "u1",
    name: String = "Playlista $id",
    description: String? = null,
    visibility: Visibility = Visibility.Public,
    itemCount: Int = 0,
    containsItemId: String? = null,
) = PlaylistSummary(
    id = id,
    name = name,
    description = description,
    visibility = visibility,
    ownerId = ownerId,
    ownerName = "Autor $ownerId",
    createdAtMillis = 0,
    itemCount = itemCount,
    containsItemId = containsItemId,
)

fun summaries(from: Int, count: Int, ownerId: String = "u1"): List<PlaylistSummary> =
    (from until from + count).map { summary("p$it", ownerId) }

/** `eN` — wpis z nagraniem `rN`. */
fun entry(n: Int) = PlaylistEntry("e$n", rec("r$n"))

/** `e†` — wpis po usuniętym nagraniu. */
val E_DELETED = PlaylistEntry("e-del", null)

/** `pl(owner, items)` ze specyfikacji — `itemCount = items.size`, nazwa „Bieganie”, opis „opis”, Public. */
fun pl(
    owner: String,
    items: List<PlaylistEntry> = listOf(entry(1), entry(2), entry(3)),
    id: String = "p1",
    name: String = "Bieganie",
    description: String? = "opis",
    visibility: Visibility = Visibility.Public,
    itemCount: Int = items.size,
) = Playlist(
    id = id,
    name = name,
    description = description,
    visibility = visibility,
    ownerId = owner,
    ownerName = "Autor $owner",
    createdAtMillis = 0,
    itemCount = itemCount,
    items = items,
)
