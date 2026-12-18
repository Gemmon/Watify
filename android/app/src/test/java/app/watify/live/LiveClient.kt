package app.watify.live

import app.watify.ui.testing.testString
import app.watify.core.ApiResult
import app.watify.core.SystemClock
import app.watify.core.error.ProblemTranslator
import app.watify.core.network.JsonCorrectionsCall
import app.watify.core.network.LocalhostDns
import app.watify.core.network.Network
import app.watify.data.account.DefaultAccountRepository
import app.watify.data.account.SessionState
import app.watify.data.home.DefaultHomeRepository
import app.watify.data.legal.DefaultLegalRepository
import app.watify.data.listens.ListenSender
import app.watify.data.playlists.DefaultPlaylistsRepository
import app.watify.data.profile.DefaultProfileRepository
import app.watify.data.safety.DefaultSafetyRepository
import app.watify.data.social.DefaultCommentsRepository
import app.watify.data.social.DefaultLikesRepository
import app.watify.data.tracks.DefaultPeaksRepository
import app.watify.data.tracks.DefaultTracksRepository
import app.watify.data.upload.OkHttpStoragePut
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadJobStore
import app.watify.data.upload.Uploader
import app.watify.data.upload.UploadFiles
import app.watify.data.users.CachedUserNames
import app.watify.data.users.DefaultUsersRepository
import app.watify.fakes.FakeSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import org.junit.Assume.assumeTrue

/** One install of the app without its screens: the real repositories against a real API. */
class LiveClient(files: UploadFiles = UploadFiles { null }) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = FakeSessionStore()
    val network = Network(url(), store, LocalhostDns)
    private val api = network.api
    private val names = CachedUserNames(api.follows, scope)
    val account = DefaultAccountRepository(api, store, network.refresher, scope)
    private val userId = account.session.filter { it !is SessionState.Loading }
        .map { (it as? SessionState.LoggedIn)?.user?.id }.distinctUntilChanged()
    val tracks = DefaultTracksRepository(api, names, JsonCorrectionsCall(api.nullable))
    val peaks = DefaultPeaksRepository(network.storageClient)
    val home = DefaultHomeRepository(api, names)
    val likes = DefaultLikesRepository(api.engagement, names, userId, scope)
    val comments = DefaultCommentsRepository(api.comments)
    val users = DefaultUsersRepository(api, names)
    val playlists = DefaultPlaylistsRepository(api.playlists, names)
    val safety = DefaultSafetyRepository(api.moderation)
    val legal = DefaultLegalRepository(api.legal)
    private val put = OkHttpStoragePut(network.storageClient)
    val profile = DefaultProfileRepository(api, store, network.refresher, account, names, put)
    val jobs = MemoryJobStore()
    val uploader = Uploader(api, tracks, jobs, put, files, ProblemTranslator { id, args -> testString(id, *args) }, SystemClock)
    fun listenSender(store: app.watify.data.listens.ListenStore) = ListenSender(api.engagement, store)

    /** Does what the web page behind the link in the email does. */
    suspend fun openVerificationLink(email: String) {
        val token = mailToken(email, "verify-email")
        app.watify.core.network.apiCall { api.auth.verifyEmail(app.watify.api.models.EmailTokenRequest(token)) }.ok()
    }

    companion object {
        /** Set by -Pwatify.live; without it the live tests are skipped. */
        fun url(): String {
            val url = System.getProperty("watify.live").orEmpty()
            assumeTrue("needs -Pwatify.live=<API URL>", url.isNotEmpty())
            return url
        }

        /** Emails of the local stack are lines in the API log. */
        private fun mailToken(email: String, path: String): String {
            val container = System.getProperty("watify.live.container").orEmpty()
            assumeTrue("needs -Pwatify.live.container=<API container>", container.isNotEmpty())
            val link = Regex("""/$path\?token=([\w.~%-]+)""")
            repeat(20) {
                val log = ProcessBuilder("docker", "logs", "--since", "10m", container)
                    .redirectErrorStream(true).start().inputStream.bufferedReader().readText()
                log.lines().lastOrNull { email in it && path in it }
                    ?.let { line -> link.find(line) }?.let { return it.groupValues[1] }
                Thread.sleep(250)
            }
            error("no $path email for $email in the log of $container")
        }
    }
}

fun <T> ApiResult<T>.ok(): T = when (this) {
    is ApiResult.Success -> value
    is ApiResult.Failure -> throw AssertionError("expected a success, got $failure")
}

class MemoryJobStore : UploadJobStore {
    override val jobs = MutableStateFlow<List<UploadJob>>(emptyList())
    override suspend fun get(id: String) = jobs.value.firstOrNull { it.id == id }
    override suspend fun put(job: UploadJob) {
        jobs.value = jobs.value.filterNot { it.id == job.id } + job
    }
    override suspend fun update(id: String, change: (UploadJob) -> UploadJob): UploadJob? =
        get(id)?.let(change)?.also { put(it) }
    override suspend fun remove(id: String) {
        jobs.value = jobs.value.filterNot { it.id == id }
    }
}
