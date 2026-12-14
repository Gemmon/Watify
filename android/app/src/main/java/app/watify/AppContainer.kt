package app.watify

import android.content.Context
import app.watify.core.Clock
import app.watify.core.SystemClock
import app.watify.core.error.ErrorTranslator
import app.watify.core.error.PolishErrorTranslator
import app.watify.core.network.WatifyApi
import app.watify.core.network.createApi
import app.watify.core.network.createOkHttpClient
import app.watify.core.session.DataStoreSessionStore
import app.watify.core.session.KeystoreTokenCipher
import app.watify.core.session.SessionStore
import app.watify.core.session.sessionDataStore
import app.watify.core.settings.DataStoreSettingsStore
import app.watify.core.settings.SettingsStore
import app.watify.core.settings.settingsDataStore
import app.watify.data.playlists.DefaultPlaylistsRepository
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.account.AccountRepository
import app.watify.data.account.DefaultAccountRepository
import app.watify.data.ratings.DefaultRatingsRepository
import app.watify.data.ratings.RatingsRepository
import app.watify.data.recordings.DefaultRecordingsRepository
import app.watify.data.recordings.RecordingsRepository
import app.watify.data.social.CommentsRepository
import app.watify.data.social.DefaultCommentsRepository
import app.watify.data.social.DefaultLikesRepository
import app.watify.data.social.LikesRepository
import app.watify.data.upload.ContentResolverFiles
import app.watify.data.upload.DefaultUploadRepository
import app.watify.data.upload.UploadRepository
import app.watify.data.users.DefaultUsersRepository
import app.watify.data.users.UsersRepository
import app.watify.player.MediaControllerMusicPlayer
import app.watify.player.PlayerStateHolder
import app.watify.player.queue.DataStorePlayerStateStore
import app.watify.player.queue.PlayerStateStore
import app.watify.player.queue.playerDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Ręczne DI: jedna instancja na proces (tworzona w [WatifyApp]). */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Zakres życia aplikacji (odtwarzanie sesji, obserwacja tokenu). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val clock: Clock = SystemClock

    val sessionStore: SessionStore = DataStoreSessionStore(appContext.sessionDataStore, KeystoreTokenCipher())

    val api: WatifyApi = createApi(BuildConfig.API_BASE_URL, createOkHttpClient(sessionStore))

    val errorTranslator: ErrorTranslator = PolishErrorTranslator()

    val recordingsRepository: RecordingsRepository = DefaultRecordingsRepository(api.recordings)

    val ratingsRepository: RatingsRepository = DefaultRatingsRepository(api.ratings)

    val likesRepository: LikesRepository = DefaultLikesRepository(api.likes)

    val commentsRepository: CommentsRepository = DefaultCommentsRepository(api.comments)

    val usersRepository: UsersRepository = DefaultUsersRepository(api.users)

    val playlistsRepository: PlaylistsRepository = DefaultPlaylistsRepository(api.playlists, api.users)

    /** Ustawienia (motyw) — zwykły DataStore, bez szyfrowania. */
    val settingsStore: SettingsStore = DataStoreSettingsStore(appContext.settingsDataStore)

    val uploadRepository: UploadRepository = DefaultUploadRepository(api.recordings)

    val accountRepository: AccountRepository = DefaultAccountRepository(api.auth, sessionStore, appScope)

    /** Trwały stan odtwarzacza (kolejka, pozycja) — używa go serwis. */
    val playerStateStore: PlayerStateStore = DataStorePlayerStateStore(appContext.playerDataStore)

    /** SV2: stan silnika z serwisu dla UI. */
    val playerStateHolder: PlayerStateHolder = PlayerStateHolder()

    /** SV5: jedyny odtwarzacz widziany z UI (komendy przez MediaController do serwisu). */
    val musicPlayer: MediaControllerMusicPlayer = MediaControllerMusicPlayer(appContext, playerStateHolder)

    val files: ContentResolverFiles = ContentResolverFiles(appContext.contentResolver)
}
