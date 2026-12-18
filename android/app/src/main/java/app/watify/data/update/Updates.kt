package app.watify.data.update

import app.watify.api.apis.AppApi
import app.watify.api.models.AndroidRelease
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.map
import app.watify.core.network.apiCall
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// The update check of V1 to V6 in docs/mobile/android-contract.md (D-096).

/**
 * The latest release as the app needs it. The `download_url` of the answer is left out on purpose: it
 * is a credential, and "Download" opens the stable `/api/app/android/apk` link instead (V4).
 */
data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val minSdk: Int,
)

/** What the API says is the latest release; `Success(null)` is "no release yet" (a 404 `no-android-release`). */
fun interface ReleaseSource {
    suspend fun latest(): ApiResult<ReleaseInfo?>
}

class ApiReleaseSource(private val api: AppApi) : ReleaseSource {
    override suspend fun latest(): ApiResult<ReleaseInfo?> {
        val result: ApiResult<AndroidRelease> = apiCall { api.getAndroidRelease() }
        if (result is ApiResult.Failure && result.failure.isNoRelease()) return ApiResult.Success(null)
        return result.map { ReleaseInfo(it.versionCode, it.versionName, it.notes, it.minSdk) }
    }

    private fun ApiFailure.isNoRelease() =
        this is ApiFailure.Http && status == 404 && body?.contains(NO_RELEASE) == true

    private companion object {
        const val NO_RELEASE = "problems/no-android-release"
    }
}

/** What is remembered between starts (V2, V5). */
data class UpdateMemory(
    /** When the API last answered, in ms since the epoch. */
    val lastAnswerAt: Long? = null,
    /** The version that "Later" put off, and when. */
    val laterVersionCode: Int? = null,
    val laterAt: Long? = null,
)

interface UpdateStore {
    suspend fun load(): UpdateMemory
    suspend fun saveAnswer(at: Long)
    suspend fun saveLater(versionCode: Int, at: Long)
}

/** The rules of V1, V3 and V5 as plain functions. */
object UpdatePolicy {
    val CHECK_EVERY_MS: Long = TimeUnit.HOURS.toMillis(24)
    val LATER_FOR_MS: Long = TimeUnit.DAYS.toMillis(7)

    /** V1: the last answer is more than 24 hours old, or there is none. A time in the future (the clock was set back) counts as due. */
    fun isDue(lastAnswerAt: Long?, now: Long): Boolean =
        lastAnswerAt == null || now < lastAnswerAt || now - lastAnswerAt > CHECK_EVERY_MS

    /** V3: newer than the app, and the phone can run it. */
    fun isOffered(release: ReleaseInfo, installedCode: Int, sdkInt: Int): Boolean =
        release.versionCode > installedCode && sdkInt >= release.minSdk

    /** V5: "Later" holds for 7 days for the same version only; a newer one is never held back. */
    fun isPutOff(release: ReleaseInfo, memory: UpdateMemory, now: Long): Boolean {
        val code = memory.laterVersionCode ?: return false
        val at = memory.laterAt ?: return false
        return code == release.versionCode && now >= at && now - at < LATER_FOR_MS
    }
}

sealed interface CheckOutcome {
    /** An automatic check that was not due, not allowed, or held back by "Later". */
    data object Skipped : CheckOutcome

    /** The app is as new as the release, newer, or too old a phone for it; or there is no release. */
    data object UpToDate : CheckOutcome

    data class Available(val release: ReleaseInfo) : CheckOutcome

    data object Failed : CheckOutcome
}

/**
 * Decides when to ask and what the answer means. [autoEnabled] is false in debug builds (V1);
 * [installedCode] is `BuildConfig.VERSION_CODE` and [sdkInt] the phone's `Build.VERSION.SDK_INT`.
 */
class UpdateChecker(
    private val source: ReleaseSource,
    private val store: UpdateStore,
    private val clock: Clock,
    private val installedCode: Int,
    private val sdkInt: Int,
    private val autoEnabled: Boolean = true,
) {
    // One check at a time: a start and a tap on "Check for updates" must not race over the store.
    private val mutex = Mutex()

    // A failed try is not stored (V2), but this process does not repeat it within 24 hours.
    private var failedAt: Long? = null

    /** V1 and V2: the check at start and on foreground. */
    suspend fun checkIfDue(): CheckOutcome = mutex.withLock {
        if (!autoEnabled) return CheckOutcome.Skipped
        val now = clock.nowMillis()
        val memory = store.load()
        if (!UpdatePolicy.isDue(memory.lastAnswerAt, now)) return CheckOutcome.Skipped
        if (!UpdatePolicy.isDue(failedAt, now)) return CheckOutcome.Skipped
        val outcome = ask(now)
        if (outcome is CheckOutcome.Available && UpdatePolicy.isPutOff(outcome.release, memory, now)) CheckOutcome.Skipped else outcome
    }

    /** V6: at once, whatever the time of the last check, "Later" and the build type. */
    suspend fun checkNow(): CheckOutcome = mutex.withLock {
        ask(clock.nowMillis())
    }

    /** V5: puts [release] off for 7 days. */
    suspend fun later(release: ReleaseInfo) {
        store.saveLater(release.versionCode, clock.nowMillis())
    }

    private suspend fun ask(now: Long): CheckOutcome =
        when (val result = source.latest()) {
            is ApiResult.Failure -> {
                failedAt = now
                CheckOutcome.Failed
            }
            is ApiResult.Success -> {
                failedAt = null
                store.saveAnswer(now)
                val release = result.value
                if (release != null && UpdatePolicy.isOffered(release, installedCode, sdkInt)) {
                    CheckOutcome.Available(release)
                } else {
                    CheckOutcome.UpToDate
                }
            }
        }
}
