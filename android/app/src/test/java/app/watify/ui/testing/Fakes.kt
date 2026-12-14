package app.watify.ui.testing

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.account.User
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.data.recordings.RecordingsRepository
import app.watify.data.recordings.StreamLink
import app.watify.data.recordings.Visibility
import app.watify.data.upload.PickedFile
import app.watify.data.upload.UploadRepository
import app.watify.data.upload.UploadSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.Dispatchers
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.ByteArrayInputStream

/**
 * Ustawia Dispatchers.Main na dispatcher testowy. Unconfined — zachowuje się jak Main.immediate
 * w viewModelScope (korutyna rusza od razu, do pierwszego zawieszenia).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/**
 * Kolejka odpowiedzi fałszywego wywołania. Odpowiedź natychmiastowa ([enqueue]) albo wstrzymana
 * ([enqueueGate] — wywołanie czeka, aż test uzupełni zwrócony Deferred). Wywołanie bez
 * przygotowanej odpowiedzi zawiesza się na zawsze (liczba wywołań i tak jest rejestrowana).
 */
class Responses<T> {
    private val queue = ArrayDeque<CompletableDeferred<T>>()
    fun enqueue(value: T) {
        queue.addLast(CompletableDeferred(value))
    }
    fun enqueueGate(): CompletableDeferred<T> = CompletableDeferred<T>().also { queue.addLast(it) }
    suspend fun next(): T {
        val d = queue.removeFirstOrNull() ?: awaitCancellation()
        return d.await()
    }
}

class FakeErrorTranslator : ErrorTranslator {
    override fun translate(failure: ApiFailure): String = "T:$failure"
}

fun t(failure: ApiFailure): String = "T:$failure"

class FakeClock(var now: Long = 1_000_000L) : Clock {
    override fun nowMillis(): Long = now
}

fun rec(
    id: String,
    title: String = "Nagranie $id",
    ownerId: String = "owner",
    visibility: Visibility = Visibility.Public,
) = Recording(
    id = id,
    title = title,
    authorName = "Autor",
    durationSeconds = 60.0,
    sizeBytes = 1024,
    createdAtMillis = 0,
    ownerId = ownerId,
    visibility = visibility,
)

fun recs(from: Int, count: Int): List<Recording> = (from until from + count).map { rec("r$it") }

/** Wspólny dziennik zdarzeń (repozytoria) do sprawdzania kolejności. */
class EventLog {
    val events = mutableListOf<String>()
}

class FakeRecordingsRepository(private val log: EventLog = EventLog()) : RecordingsRepository {
    val listCalls = mutableListOf<Pair<Int, Int>>()
    val getCalls = mutableListOf<String>()
    val streamLinkCalls = mutableListOf<String>()

    val listResponses = Responses<ApiResult<RecordingPage>>()
    val getResponses = Responses<ApiResult<Recording>>()
    val streamLinkResponses = Responses<ApiResult<StreamLink>>()

    override suspend fun list(limit: Int, offset: Int): ApiResult<RecordingPage> {
        listCalls += limit to offset
        log.events += "list($limit,$offset)"
        return listResponses.next()
    }

    override suspend fun get(id: String): ApiResult<Recording> {
        getCalls += id
        log.events += "get($id)"
        return getResponses.next()
    }

    override suspend fun streamLink(id: String): ApiResult<StreamLink> {
        streamLinkCalls += id
        log.events += "streamLink($id)"
        return streamLinkResponses.next()
    }

    // Etap 5.
    data class SearchCall(val query: String, val limit: Int, val offset: Int)
    data class UpdateCall(val id: String, val title: String?, val visibility: Visibility?)

    val searchCalls = mutableListOf<SearchCall>()
    val updateCalls = mutableListOf<UpdateCall>()
    val deleteCalls = mutableListOf<String>()

    val searchResponses = Responses<ApiResult<RecordingPage>>()
    val updateResponses = Responses<ApiResult<Recording>>()
    val deleteResponses = Responses<ApiResult<Unit>>()

    override suspend fun search(query: String, limit: Int, offset: Int): ApiResult<RecordingPage> {
        searchCalls += SearchCall(query, limit, offset)
        log.events += "search($query,$limit,$offset)"
        return searchResponses.next()
    }

    override suspend fun update(id: String, title: String?, visibility: Visibility?): ApiResult<Recording> {
        updateCalls += UpdateCall(id, title, visibility)
        log.events += "update($id,$title,$visibility)"
        return updateResponses.next()
    }

    override suspend fun delete(id: String): ApiResult<Unit> {
        deleteCalls += id
        log.events += "delete($id)"
        return deleteResponses.next()
    }
}

class FakeUploadRepository : UploadRepository {
    val calls = mutableListOf<Pair<String, PickedFile>>()
    /** Etap 5: widoczność każdego wywołania (równoległa do [calls]). */
    val visibilityCalls = mutableListOf<Visibility>()
    val responses = Responses<ApiResult<Recording>>()

    override suspend fun upload(title: String, file: PickedFile, visibility: Visibility): ApiResult<Recording> {
        calls += title to file
        visibilityCalls += visibility
        return responses.next()
    }
}

class FakeAccountRepository(initial: SessionState = SessionState.Guest) : AccountRepository {
    override val session = MutableStateFlow(initial)

    val loginCalls = mutableListOf<Pair<String, String>>()
    val registerCalls = mutableListOf<Triple<String, String, String>>()
    var logoutCount = 0
    var restoreCount = 0

    val loginResponses = Responses<ApiResult<User>>()
    val registerResponses = Responses<ApiResult<User>>()
    /** Gdy ustawione — logout() czeka na jego uzupełnienie. */
    var logoutGate: CompletableDeferred<Unit>? = null

    override suspend fun restore() {
        restoreCount++
    }

    override suspend fun login(email: String, password: String): ApiResult<User> {
        loginCalls += email to password
        return loginResponses.next()
    }

    override suspend fun register(email: String, password: String, displayName: String): ApiResult<User> {
        registerCalls += Triple(email, password, displayName)
        return registerResponses.next()
    }

    override suspend fun logout() {
        logoutCount++
        logoutGate?.await()
        session.value = SessionState.Guest
    }
}

val JAN = User(id = "u1", email = "jan@example.com", displayName = "Jan K")

/** Administrator (etap 5). */
val ADMIN = User(id = "u9", email = "admin@example.com", displayName = "Admin", isAdmin = true)

fun picked(name: String, sizeBytes: Long? = 3, mimeType: String? = "audio/mpeg") =
    PickedFile(name, sizeBytes, mimeType, BytesSource(byteArrayOf(1, 2, 3)))

class BytesSource(private val bytes: ByteArray) : UploadSource {
    override fun open() = ByteArrayInputStream(bytes)
}

/** Zbiera elementy przepływu (np. efektów) przez cały test. */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> TestScope.collectAll(flow: Flow<T>): List<T> {
    val out = mutableListOf<T>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect { out += it } }
    return out
}
