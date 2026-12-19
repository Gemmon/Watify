package app.watify.ui.testing

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.error.ErrorTranslator
import app.watify.core.session.User
import app.watify.data.Page
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.tracks.BpmRange
import app.watify.data.tracks.Corrections
import app.watify.data.tracks.GenreInfo
import app.watify.data.tracks.SearchPage
import app.watify.data.tracks.SearchSort
import app.watify.data.tracks.StreamLink
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackFilters
import app.watify.data.tracks.TrackSort
import app.watify.data.tracks.TracksRepository
import app.watify.data.tracks.Visibility
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Runs Dispatchers.Main on a test dispatcher. Unconfined behaves like Main.immediate in viewModelScope. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/**
 * Answers of one faked call, in order: at once ([enqueue]) or when the test completes the returned
 * Deferred ([enqueueGate]). A call without a prepared answer waits for ever, but is recorded.
 */
class Responses<T> {
    private val queue = ArrayDeque<CompletableDeferred<T>>()
    fun enqueue(value: T) {
        queue.addLast(CompletableDeferred(value))
    }
    fun enqueueGate(): CompletableDeferred<T> = CompletableDeferred<T>().also { queue.addLast(it) }
    suspend fun next(): T = (queue.removeFirstOrNull() ?: awaitCancellation()).await()
}

fun <T> Responses<ApiResult<T>>.succeed(value: T) = enqueue(ApiResult.Success(value))
fun <T> Responses<ApiResult<T>>.fail(failure: ApiFailure = ApiFailure.Network) = enqueue(ApiResult.Failure(failure))

class FakeErrorTranslator : ErrorTranslator {
    override fun string(id: Int, vararg arguments: Any): String = testString(id, *arguments)

    override fun translate(failure: ApiFailure): String = t(failure)
}

/** What [FakeErrorTranslator] makes of [failure]. */
fun t(failure: ApiFailure): String = "T:$failure"

/** An HTTP failure with an RFC 9457 body, as the API sends it. */
fun problem(status: Int, slug: String): ApiFailure.Http = ApiFailure.Http(
    status,
    """{"type":"https://watify.app/problems/$slug","title":"$slug","status":$status}""",
)

class FakeClock(var now: Long = 1_000_000L) : Clock {
    override fun nowMillis(): Long = now
}

fun rec(
    id: String,
    title: String = "Track $id",
    ownerId: String = "owner",
    visibility: Visibility = Visibility.Public,
) = Track(id = id, title = title, ownerId = ownerId, authorName = "Author", durationSeconds = 60.0, visibility = visibility)

fun recs(from: Int, count: Int): List<Track> = (from until from + count).map { rec("r$it") }

class FakeTracksRepository : TracksRepository {
    data class ListCall(val sort: TrackSort, val filters: TrackFilters, val limit: Int, val cursor: String?)
    data class SearchCall(
        val query: String?, val filters: TrackFilters, val sort: SearchSort, val limit: Int, val cursor: String?,
    )

    val listCalls = mutableListOf<ListCall>()
    val searchCalls = mutableListOf<SearchCall>()
    val mineCalls = mutableListOf<String?>()
    val getCalls = mutableListOf<String>()
    val streamLinkCalls = mutableListOf<String>()
    val similarCalls = mutableListOf<String>()
    val publishCalls = mutableListOf<String>()
    val correctCalls = mutableListOf<Pair<String, Corrections>>()
    val scaleBpmCalls = mutableListOf<Pair<String, Boolean>>()
    val clearCorrectionsCalls = mutableListOf<String>()

    val listResponses = Responses<ApiResult<Page<Track>>>()
    val searchResponses = Responses<ApiResult<SearchPage>>()
    val mineResponses = Responses<ApiResult<Page<Track>>>()
    val getResponses = Responses<ApiResult<Track>>()
    val streamLinkResponses = Responses<ApiResult<StreamLink>>()
    val similarResponses = Responses<ApiResult<List<Track>>>()
    val genresResponses = Responses<ApiResult<List<GenreInfo>>>()
    val bpmRangesResponses = Responses<ApiResult<List<BpmRange>>>()
    val publishResponses = Responses<ApiResult<Track>>()
    val correctResponses = Responses<ApiResult<Track>>()
    val scaleBpmResponses = Responses<ApiResult<Track>>()
    val clearCorrectionsResponses = Responses<ApiResult<Unit>>()

    override suspend fun list(sort: TrackSort, filters: TrackFilters, limit: Int, cursor: String?): ApiResult<Page<Track>> {
        listCalls += ListCall(sort, filters, limit, cursor)
        return listResponses.next()
    }

    override suspend fun search(
        query: String?, filters: TrackFilters, sort: SearchSort, limit: Int, cursor: String?,
    ): ApiResult<SearchPage> {
        searchCalls += SearchCall(query, filters, sort, limit, cursor)
        return searchResponses.next()
    }

    override suspend fun mine(limit: Int, cursor: String?): ApiResult<Page<Track>> {
        mineCalls += cursor
        return mineResponses.next()
    }

    override suspend fun get(id: String): ApiResult<Track> {
        getCalls += id
        return getResponses.next()
    }

    override suspend fun streamLink(id: String): ApiResult<StreamLink> {
        streamLinkCalls += id
        return streamLinkResponses.next()
    }

    override suspend fun similar(id: String, limit: Int): ApiResult<List<Track>> {
        similarCalls += id
        return similarResponses.next()
    }

    override suspend fun genres(): ApiResult<List<GenreInfo>> = genresResponses.next()
    override suspend fun bpmRanges(genre: String?): ApiResult<List<BpmRange>> = bpmRangesResponses.next()

    override suspend fun publish(id: String): ApiResult<Track> {
        publishCalls += id
        return publishResponses.next()
    }

    override suspend fun correct(id: String, corrections: Corrections): ApiResult<Track> {
        correctCalls += id to corrections
        return correctResponses.next()
    }

    override suspend fun scaleBpm(id: String, double: Boolean): ApiResult<Track> {
        scaleBpmCalls += id to double
        return scaleBpmResponses.next()
    }

    override suspend fun clearCorrections(id: String): ApiResult<Unit> {
        clearCorrectionsCalls += id
        return clearCorrectionsResponses.next()
    }
}

class FakeAccountRepository(initial: SessionState = SessionState.Guest) : AccountRepository {
    data class RegisterCall(val email: String, val password: String, val displayName: String, val termsVersion: String)

    override val session = MutableStateFlow(initial)

    val loginCalls = mutableListOf<Pair<String, String>>()
    val registerCalls = mutableListOf<RegisterCall>()
    val forgotPasswordCalls = mutableListOf<String>()
    val acceptTermsCalls = mutableListOf<String>()
    var termsVersionCount = 0
    var refreshUserCount = 0
    var logoutCount = 0
    var restoreCount = 0

    val loginResponses = Responses<ApiResult<User>>()
    val googleClientIdResponses = Responses<ApiResult<String?>>()
    val googleLoginCalls = mutableListOf<String>()
    val googleLoginResponses = Responses<ApiResult<User>>()
    val termsVersionResponses = Responses<ApiResult<String>>()
    val registerResponses = Responses<ApiResult<Unit>>()
    val forgotPasswordResponses = Responses<ApiResult<Unit>>()
    val acceptTermsResponses = Responses<ApiResult<Unit>>()
    val refreshUserResponses = Responses<ApiResult<User>>()

    /** When set, [logout] waits for it. */
    var logoutGate: CompletableDeferred<Unit>? = null

    override suspend fun restore() {
        restoreCount++
    }

    /** Like the real one, a success changes [session] before it returns. */
    override suspend fun login(email: String, password: String): ApiResult<User> {
        loginCalls += email to password
        return loginResponses.next().also { if (it is ApiResult.Success) session.value = SessionState.LoggedIn(it.value) }
    }

    override suspend fun googleServerClientId(): ApiResult<String?> = googleClientIdResponses.next()

    override suspend fun loginWithGoogle(idToken: String): ApiResult<User> {
        googleLoginCalls += idToken
        return googleLoginResponses.next().also { if (it is ApiResult.Success) session.value = SessionState.LoggedIn(it.value) }
    }

    override suspend fun currentTermsVersion(): ApiResult<String> {
        termsVersionCount++
        return termsVersionResponses.next()
    }

    override suspend fun register(
        email: String, password: String, displayName: String, termsVersion: String,
    ): ApiResult<Unit> {
        registerCalls += RegisterCall(email, password, displayName, termsVersion)
        return registerResponses.next()
    }

    override suspend fun forgotPassword(email: String): ApiResult<Unit> {
        forgotPasswordCalls += email
        return forgotPasswordResponses.next()
    }

    override suspend fun acceptTerms(version: String): ApiResult<Unit> {
        acceptTermsCalls += version
        return acceptTermsResponses.next().also {
            val state = session.value
            if (it is ApiResult.Success && state is SessionState.LoggedIn) {
                session.value = SessionState.LoggedIn(state.user.copy(termsAccepted = true))
            }
        }
    }

    override suspend fun refreshUser(): ApiResult<User> {
        refreshUserCount++
        return refreshUserResponses.next().also { if (it is ApiResult.Success) session.value = SessionState.LoggedIn(it.value) }
    }

    override suspend fun logout() {
        logoutCount++
        logoutGate?.await()
        session.value = SessionState.Guest
    }
}

val JAN = User(id = "u1", email = "jan@example.com", displayName = "Jan K")
val BOB = User(id = "u2", email = "bob@example.com", displayName = "Bob")
val JAN_IN = SessionState.LoggedIn(JAN)

/** Collects a flow (for example effects) until the end of the test. */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> TestScope.collectAll(flow: Flow<T>): List<T> {
    val out = mutableListOf<T>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect { out += it } }
    return out
}
