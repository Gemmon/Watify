package app.watify.core.network

import app.watify.api.apis.AuthApi
import app.watify.api.apis.CommentsApi
import app.watify.api.apis.LikesApi
import app.watify.api.apis.PlaylistsApi
import app.watify.api.apis.RatingsApi
import app.watify.api.apis.RecordingsApi
import app.watify.api.apis.UsersApi
import app.watify.api.infrastructure.ApiClient
import app.watify.core.session.SessionStore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Wygenerowane interfejsy API (moduł :api). */
class WatifyApi(
    val auth: AuthApi,
    val recordings: RecordingsApi,
    val ratings: RatingsApi,
    val likes: LikesApi,
    val comments: CommentsApi,
    val users: UsersApi,
    val playlists: PlaylistsApi,
)

/** OkHttp z [AuthInterceptor]. Bez logowania treści (token, hasło). */
fun createOkHttpClient(sessionStore: SessionStore): OkHttpClient =
    OkHttpClient.Builder()
        .addInterceptor(AuthInterceptor(sessionStore))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // Upload do 100 MB na wolnym łączu.
        .writeTimeout(5, TimeUnit.MINUTES)
        .build()

fun createApi(baseUrl: String, client: OkHttpClient): WatifyApi {
    val apiClient = ApiClient(baseUrl = baseUrl, okHttpClientBuilder = client.newBuilder())
    return WatifyApi(
        auth = apiClient.createService(AuthApi::class.java),
        recordings = apiClient.createService(RecordingsApi::class.java),
        ratings = apiClient.createService(RatingsApi::class.java),
        likes = apiClient.createService(LikesApi::class.java),
        comments = apiClient.createService(CommentsApi::class.java),
        users = apiClient.createService(UsersApi::class.java),
        playlists = apiClient.createService(PlaylistsApi::class.java),
    )
}
