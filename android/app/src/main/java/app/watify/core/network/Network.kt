package app.watify.core.network

import app.watify.BuildConfig
import app.watify.api.apis.AppApi
import app.watify.api.apis.AuthApi
import app.watify.api.apis.BrowseApi
import app.watify.api.apis.CommentsApi
import app.watify.api.apis.EngagementApi
import app.watify.api.apis.FollowsApi
import app.watify.api.apis.LegalApi
import app.watify.api.apis.ModerationApi
import app.watify.api.apis.PlaylistsApi
import app.watify.api.apis.RecsApi
import app.watify.api.apis.SearchApi
import app.watify.api.apis.TracksApi
import app.watify.api.apis.UploadsApi
import app.watify.api.apis.UsersApi
import app.watify.api.infrastructure.ApiClient
import app.watify.api.models.RefreshRequest
import app.watify.core.map
import app.watify.core.session.SessionStore
import app.watify.core.session.Tokens
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Dns
import okhttp3.OkHttpClient

/** The generated API interfaces (module `:api`). */
class WatifyApi(apiClient: ApiClient) {
    val app: AppApi = apiClient.createService(AppApi::class.java)
    val auth: AuthApi = apiClient.createService(AuthApi::class.java)
    val browse: BrowseApi = apiClient.createService(BrowseApi::class.java)
    val comments: CommentsApi = apiClient.createService(CommentsApi::class.java)
    val engagement: EngagementApi = apiClient.createService(EngagementApi::class.java)
    val follows: FollowsApi = apiClient.createService(FollowsApi::class.java)
    val legal: LegalApi = apiClient.createService(LegalApi::class.java)
    val moderation: ModerationApi = apiClient.createService(ModerationApi::class.java)
    val playlists: PlaylistsApi = apiClient.createService(PlaylistsApi::class.java)
    val recs: RecsApi = apiClient.createService(RecsApi::class.java)
    val search: SearchApi = apiClient.createService(SearchApi::class.java)
    val tracks: TracksApi = apiClient.createService(TracksApi::class.java)
    val uploads: UploadsApi = apiClient.createService(UploadsApi::class.java)
    val users: UsersApi = apiClient.createService(UsersApi::class.java)
    val nullable: NullableFieldsApi = apiClient.createService(NullableFieldsApi::class.java)
}

/** Everything that talks over the network. Nothing here logs bodies (tokens, passwords). */
class Network(
    baseUrl: String,
    store: SessionStore,
    dns: Dns = Dns.SYSTEM,
    /** Sent as `X-Client-Version` (S1). */
    clientVersion: Int = BuildConfig.VERSION_CODE,
) {
    private val clientHeader = ClientHeaderInterceptor(clientVersion)

    /** For presigned URLs: no token and no client header, which would break or leak into them. */
    val storageClient: OkHttpClient = OkHttpClient.Builder()
        .dns(dns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.MINUTES)
        .build()

    private val plainClient: OkHttpClient = OkHttpClient.Builder()
        .dns(dns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(clientHeader)
        .build()

    /** Own dispatcher: a refresh must not wait for the requests that are waiting for it. */
    private val refreshApi: AuthApi =
        ApiClient(baseUrl = baseUrl, okHttpClientBuilder = OkHttpClient.Builder()
            .dns(dns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(clientHeader))
            .createService(AuthApi::class.java)

    val refresher: TokenRefresher = TokenRefresher(store) { refresh ->
        apiCall { refreshApi.refreshTokens(RefreshRequest(refreshToken = refresh)) }
            .map { Tokens(access = it.accessToken, refresh = it.refreshToken ?: refresh) }
    }

    private val _termsRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Something was refused until the user accepts the current terms. */
    val termsRequired: SharedFlow<Unit> = _termsRequired.asSharedFlow()

    val api: WatifyApi = WatifyApi(
        ApiClient(
            baseUrl = baseUrl,
            okHttpClientBuilder = plainClient.newBuilder()
                .addInterceptor(TermsInterceptor { _termsRequired.tryEmit(Unit) })
                .addInterceptor(AuthInterceptor(store, refresher)),
        ),
    )
}
