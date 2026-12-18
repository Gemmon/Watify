package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.AndroidRelease
import app.watify.api.models.Problem

interface AppApi {
    /**
     * GET app/android/apk
     * Download the latest Android APK
     * Public, no account needed. Redirects (302) to a fresh presigned URL of the latest APK, so this path is a stable link to open in a browser or to share. 404 &#x60;no-android-release&#x60; before the first release; rate-limited per client address.
     * Responses:
     *  - 302: Successful Response
     *  - 404: Not Found
     *  - 429: Too Many Requests
     *  - 503: Service Unavailable
     *
     * @return [Unit]
     */
    @GET("app/android/apk")
    suspend fun downloadAndroidApk(): Response<Unit>

    /**
     * GET app/android
     * The latest Android release
     * Public, no account needed. The version, size, SHA-256 and signing certificate fingerprint of the latest APK, with a presigned &#x60;download_url&#x60; valid for an hour. 404 &#x60;no-android-release&#x60; before the first release. The release information is cached for a minute; rate-limited per client address.
     * Responses:
     *  - 200: Successful Response
     *  - 404: Not Found
     *  - 429: Too Many Requests
     *  - 503: Service Unavailable
     *
     * @return [AndroidRelease]
     */
    @GET("app/android")
    suspend fun getAndroidRelease(): Response<AndroidRelease>

}
