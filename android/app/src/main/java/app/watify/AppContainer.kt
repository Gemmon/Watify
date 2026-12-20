package app.watify

import android.content.Context
import android.os.Build
import androidx.core.content.ContextCompat
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.SystemClock
import app.watify.core.error.ErrorTranslator
import app.watify.core.error.ProblemTranslator
import app.watify.core.network.JsonCorrectionsCall
import app.watify.core.network.LocalhostDns
import app.watify.core.network.Network
import app.watify.core.session.DataStoreSessionStore
import app.watify.core.session.KeystoreTokenCipher
import app.watify.core.session.SessionStore
import app.watify.core.session.sessionDataStore
import app.watify.core.settings.DataStoreSettingsStore
import app.watify.core.settings.DataStorePlaybackSpeedStore
import app.watify.core.settings.DataStoreTempoTickStore
import app.watify.core.settings.PlaybackSpeedStore
import app.watify.core.settings.SettingsStore
import app.watify.core.settings.TempoTickStore
import app.watify.core.settings.currentLanguage
import app.watify.core.settings.settingsDataStore
import app.watify.data.account.AccountRepository
import app.watify.data.account.DefaultAccountRepository
import app.watify.data.account.SessionState
import app.watify.data.history.DefaultHistoryRepository
import app.watify.data.history.HistoryRepository
import app.watify.data.home.DefaultHomeRepository
import app.watify.data.home.HomeRepository
import app.watify.data.legal.DefaultLegalRepository
import app.watify.data.legal.LegalRepository
import app.watify.data.listens.DataStoreListenStore
import app.watify.data.listens.ListenRecorder
import app.watify.data.listens.ListenSender
import app.watify.data.listens.ListenStore
import app.watify.data.listens.ListenWorker
import app.watify.data.listens.listensDataStore
import app.watify.data.playlists.DefaultPlaylistsRepository
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.profile.DefaultProfileRepository
import app.watify.data.profile.ProfileRepository
import app.watify.data.safety.DefaultSafetyRepository
import app.watify.data.safety.SafetyRepository
import app.watify.data.social.CommentsRepository
import app.watify.data.social.DefaultCommentsRepository
import app.watify.data.social.DefaultLikesRepository
import app.watify.data.social.LikesRepository
import app.watify.data.tracks.DefaultPeaksRepository
import app.watify.data.tracks.DefaultTracksRepository
import app.watify.data.tracks.PeaksRepository
import app.watify.data.tracks.TracksRepository
import app.watify.data.update.ApiReleaseSource
import app.watify.data.update.DataStoreUpdateStore
import app.watify.data.update.UpdateChecker
import app.watify.data.upload.ContentResolverFiles
import app.watify.data.upload.DataStoreUploadJobStore
import app.watify.data.upload.DefaultUploadsRepository
import app.watify.data.upload.EmbeddedCovers
import app.watify.data.tracks.DefaultTrackEditingRepository
import app.watify.data.tracks.TrackEditingRepository
import app.watify.data.upload.OkHttpStoragePut
import app.watify.data.upload.StoragePut
import app.watify.data.upload.UploadJobStore
import app.watify.data.upload.Uploader
import app.watify.data.upload.UploadsRepository
import app.watify.data.upload.WorkManagerUploadQueue
import app.watify.data.upload.uploadsDataStore
import app.watify.data.users.CachedUserNames
import app.watify.data.users.DefaultUsersRepository
import app.watify.data.users.UserNames
import app.watify.data.users.UsersRepository
import app.watify.player.AudioCache
import app.watify.player.TrackPreloader
import app.watify.player.ListenEnd
import app.watify.player.ListenTracker
import app.watify.player.MediaControllerMusicPlayer
import app.watify.player.PlayerStateHolder
import app.watify.player.queue.DataStorePlayerStateStore
import app.watify.player.queue.PlayerStateStore
import app.watify.player.queue.playerDataStore
import app.watify.ui.common.CoverInterceptor
import app.watify.ui.common.CoverLinks
import app.watify.ui.common.CoverRef
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okio.Path.Companion.toOkioPath
import java.io.File

/** Manual dependency injection: one instance per process, made in [WatifyApp] (ADR 0068). */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Lives as long as the process. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val clock: Clock = SystemClock
    val errorTranslator: ErrorTranslator = ProblemTranslator { id, args ->
        ContextCompat.getContextForLanguage(appContext).getString(id, *args)
    }

    private val sessionStore: SessionStore = DataStoreSessionStore(appContext.sessionDataStore, KeystoreTokenCipher())
    private val network = Network(
        BuildConfig.API_BASE_URL,
        sessionStore,
        dns = if (BuildConfig.DEBUG) LocalhostDns else Dns.SYSTEM,
    )
    private val api = network.api
    val termsRequired: SharedFlow<Unit> = network.termsRequired

    private val accounts = DefaultAccountRepository(api, sessionStore, network.refresher, appScope) {
        currentLanguage(appContext).tag
    }
    val accountRepository: AccountRepository = accounts

    suspend fun saveLanguage(tag: String): ApiResult<Unit> {
        val session = accountRepository.session.first { it !is SessionState.Loading }
        val user = (session as? SessionState.LoggedIn)?.user
        return if (user == null) ApiResult.Success(Unit) else accounts.updateLocale(user.id, tag)
    }

    /** Id of the signed-in user, null for a guest; nothing until the session is known. */
    private val userId: Flow<String?> = accountRepository.session
        .filter { it !is SessionState.Loading }
        .map { (it as? SessionState.LoggedIn)?.user?.id }
        .distinctUntilChanged()

    private val cachedNames = CachedUserNames(api.follows, appScope)
    val userNames: UserNames = cachedNames

    val tracksRepository: TracksRepository = DefaultTracksRepository(api, userNames, JsonCorrectionsCall(api.nullable))
    val peaksRepository: PeaksRepository = DefaultPeaksRepository(network.storageClient)
    val homeRepository: HomeRepository = DefaultHomeRepository(api, userNames)
    val likesRepository: LikesRepository = DefaultLikesRepository(api.engagement, userNames, userId, appScope)
    val historyRepository: HistoryRepository = DefaultHistoryRepository(api.engagement, userNames)
    val commentsRepository: CommentsRepository = DefaultCommentsRepository(api.comments)
    val usersRepository: UsersRepository = DefaultUsersRepository(api, cachedNames)
    val playlistsRepository: PlaylistsRepository = DefaultPlaylistsRepository(api.playlists, userNames)
    val safetyRepository: SafetyRepository = DefaultSafetyRepository(api.moderation)
    val legalRepository: LegalRepository = DefaultLegalRepository(api.legal)

    /** The theme; plain, as it is no secret. */
    val settingsStore: SettingsStore = DataStoreSettingsStore(appContext.settingsDataStore)

    /** Whether the tempo slider ticks; in the same file as the theme. */
    val tempoTickStore: TempoTickStore = DataStoreTempoTickStore(appContext.settingsDataStore)

    /** The playback speed (D-085); the playback service applies it, the player screen sets it. */
    val playbackSpeedStore: PlaybackSpeedStore = DataStorePlaybackSpeedStore(appContext.settingsDataStore)

    /** The check for a newer release (V1 to V6); a debug build never checks by itself. */
    val updateChecker = UpdateChecker(
        source = ApiReleaseSource(api.app),
        store = DataStoreUpdateStore(appContext.settingsDataStore),
        clock = clock,
        installedCode = BuildConfig.VERSION_CODE,
        sdkInt = Build.VERSION.SDK_INT,
        autoEnabled = !BuildConfig.DEBUG,
    )

    // --- Uploads ---

    val files = ContentResolverFiles(appContext.contentResolver)
    private val storagePut: StoragePut = OkHttpStoragePut(network.storageClient)
    val trackEditingRepository: TrackEditingRepository =
        DefaultTrackEditingRepository(api, api.nullable, userNames, storagePut)
    val uploadJobStore: UploadJobStore = DataStoreUploadJobStore(appContext.uploadsDataStore)
    val embeddedCovers = EmbeddedCovers.create(appContext, uploadJobStore)
    val uploader = Uploader(api, tracksRepository, uploadJobStore, storagePut, files, errorTranslator, clock)
    val uploadsRepository: UploadsRepository =
        DefaultUploadsRepository(uploadJobStore, WorkManagerUploadQueue(appContext), userId, uploader.progress)
    val profileRepository: ProfileRepository =
        DefaultProfileRepository(api, sessionStore, network.refresher, accountRepository, cachedNames, storagePut)

    // --- Playback ---

    /** The queue and the position; used by the playback service. */
    val playerStateStore: PlayerStateStore = DataStorePlayerStateStore(appContext.playerDataStore)

    /** The state of the engine in the service, for the screens. */
    val playerStateHolder = PlayerStateHolder()

    /** The only player the screens know: it sends commands to the service. */
    val musicPlayer = MediaControllerMusicPlayer(appContext, playerStateHolder)
    val audioCache: AudioCache by lazy { AudioCache(appContext, network.storageClient) }

    /** Main thread only, like the engine that asks it. */
    val trackPreloader = TrackPreloader(
        tracks = tracksRepository,
        peaks = peaksRepository,
        clock = clock,
        scope = mainScope,
        audio = { id, url -> audioCache.preload(id, url) },
        cover = { track ->
            track.coverLargeUrl?.let { url ->
                val ref = CoverRef(track.id, isLarge = true, url = url, version = track.coverVersion)
                SingletonImageLoader.get(appContext).enqueue(ImageRequest.Builder(appContext).data(ref).build())
            }
        },
    )

    private val listenStore: ListenStore = DataStoreListenStore(appContext.listensDataStore)
    val listenSender = ListenSender(api.engagement, listenStore)
    private val listenRecorder = ListenRecorder(
        listenStore,
        listenSender,
        currentUser = { (accountRepository.session.value as? SessionState.LoggedIn)?.user?.id },
        clock = clock,
        scope = appScope,
        sendLater = { ListenWorker.schedule(appContext) },
    )

    /** Main thread only, like the engine that reports to it. */
    val listenTracker = ListenTracker(listenRecorder, clock)

    // --- Covers ---

    private val coverCache: DiskCache by lazy {
        DiskCache.Builder()
            .directory(File(appContext.cacheDir, "covers").toOkioPath())
            .maxSizeBytes(COVER_CACHE_BYTES)
            .build()
    }

    fun createImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(CoverInterceptor({ coverCache }, ::coverLinks))
            add(OkHttpNetworkFetcherFactory(callFactory = { network.storageClient }))
        }
        .diskCache { coverCache }
        .build()

    private suspend fun coverLinks(trackId: String): CoverLinks? =
        (tracksRepository.get(trackId) as? ApiResult.Success)?.value?.let { CoverLinks(it.coverSmallUrl, it.coverLargeUrl, it.coverVersion) }

    // --- The life of the app ---

    /** Restores the session; after that, and after every login, goes on with interrupted work. */
    fun start() {
        appScope.launch { accountRepository.restore() }
        mainScope.launch { userId.drop(1).collect { trackPreloader.clear() } }
        appScope.launch {
            userId.collect { id ->
                if (id != null) {
                    uploadsRepository.resume()
                    listenRecorder.sendSoon()
                }
            }
        }
    }

    /** Waits for the session; null for a guest. */
    suspend fun awaitUserId(): String? = userId.first()

    /** Closes the open listen and sends what waits, while the tokens still work (E2, E7). */
    suspend fun beforeLogout() {
        withContext(Dispatchers.Main) { listenTracker.end(ListenEnd.Stop, musicPlayer.state.value.positionMs) }
        listenRecorder.finish()
    }

    private companion object {
        const val COVER_CACHE_BYTES = 64L * 1024 * 1024
    }
}
