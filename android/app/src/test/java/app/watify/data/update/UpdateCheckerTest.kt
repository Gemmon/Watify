package app.watify.data.update

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.fakes.Fixtures
import app.watify.core.network.Network
import app.watify.fakes.FakeSessionStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** V1 to V5 in docs/mobile/android-contract.md: when to ask, what the answer means, what "Later" holds back. */
class UpdateCheckerTest {
    private val hour = TimeUnit.HOURS.toMillis(1)
    private val day = TimeUnit.DAYS.toMillis(1)
    private var now = 100 * day

    private val source = FakeReleaseSource()
    private val store = FakeUpdateStore()

    private fun checker(installed: Int = 10, sdk: Int = 34, auto: Boolean = true) =
        UpdateChecker(source, store, Clock { now }, installed, sdk, auto)

    private fun release(code: Int = 11, minSdk: Int = 26) = ReleaseInfo(code, "1.0.$code", "Notes", minSdk)

    // --- V3: newer, older, same, too new for the phone ---

    @Test
    fun `a newer release is offered`() = runBlocking {
        source.answer = ApiResult.Success(release(11))
        assertEquals(CheckOutcome.Available(release(11)), checker().checkIfDue())
    }

    @Test
    fun `the same or an older release is not offered`() = runBlocking {
        source.answer = ApiResult.Success(release(10))
        assertEquals(CheckOutcome.UpToDate, checker().checkNow())
        source.answer = ApiResult.Success(release(9))
        assertEquals(CheckOutcome.UpToDate, checker().checkNow())
    }

    @Test
    fun `a release that needs a newer Android than the phone has is not offered`() = runBlocking {
        source.answer = ApiResult.Success(release(11, minSdk = 35))
        assertEquals(CheckOutcome.UpToDate, checker(sdk = 34).checkNow())
        source.answer = ApiResult.Success(release(11, minSdk = 34))
        assertEquals(CheckOutcome.Available(release(11, minSdk = 34)), checker(sdk = 34).checkNow())
    }

    // --- V1: due or not ---

    @Test
    fun `the first start asks and stores the time of the answer`() = runBlocking {
        source.answer = ApiResult.Success(release(10))
        checker().checkIfDue()
        assertEquals(1, source.calls)
        assertEquals(now, store.memory.lastAnswerAt)
    }

    @Test
    fun `a check less than 24 hours after the last answer does not ask`() = runBlocking {
        store.memory = UpdateMemory(lastAnswerAt = now - 23 * hour)
        source.answer = ApiResult.Success(release(11))
        assertEquals(CheckOutcome.Skipped, checker().checkIfDue())
        assertEquals(0, source.calls)
    }

    @Test
    fun `a check more than 24 hours after the last answer asks`() = runBlocking {
        store.memory = UpdateMemory(lastAnswerAt = now - 25 * hour)
        source.answer = ApiResult.Success(release(11))
        assertEquals(CheckOutcome.Available(release(11)), checker().checkIfDue())
        assertEquals(1, source.calls)
    }

    @Test
    fun `a last answer in the future, after the clock was set back, counts as due`() {
        assertTrue(UpdatePolicy.isDue(now + hour, now))
        assertFalse(UpdatePolicy.isDue(now - hour, now))
        assertTrue(UpdatePolicy.isDue(null, now))
        assertFalse(UpdatePolicy.isDue(now - 24 * hour, now))
        assertTrue(UpdatePolicy.isDue(now - 24 * hour - 1, now))
    }

    @Test
    fun `a debug build never checks by itself, but the button still works`() = runBlocking {
        source.answer = ApiResult.Success(release(11))
        val debug = checker(auto = false)
        assertEquals(CheckOutcome.Skipped, debug.checkIfDue())
        assertEquals(0, source.calls)
        assertEquals(CheckOutcome.Available(release(11)), debug.checkNow())
    }

    @Test
    fun `checking at once ignores the 24 hours`() = runBlocking {
        store.memory = UpdateMemory(lastAnswerAt = now - hour)
        source.answer = ApiResult.Success(release(11))
        assertEquals(CheckOutcome.Available(release(11)), checker().checkNow())
        assertEquals(1, source.calls)
    }

    // --- V2: silence, no loop, no release ---

    @Test
    fun `a failure stores nothing and is not repeated by the same process within 24 hours`() = runBlocking {
        source.answer = ApiResult.Failure(ApiFailure.Network)
        val checker = checker()
        assertEquals(CheckOutcome.Failed, checker.checkIfDue())
        assertNull(store.memory.lastAnswerAt)
        assertEquals(CheckOutcome.Skipped, checker.checkIfDue())
        now += 23 * hour
        assertEquals(CheckOutcome.Skipped, checker.checkIfDue())
        assertEquals(1, source.calls)
        now += 2 * hour
        source.answer = ApiResult.Success(release(11))
        assertEquals(CheckOutcome.Available(release(11)), checker.checkIfDue())
        assertEquals(2, source.calls)
    }

    @Test
    fun `a new start tries again after a failure`() = runBlocking {
        source.answer = ApiResult.Failure(ApiFailure.Http(503, null))
        assertEquals(CheckOutcome.Failed, checker().checkIfDue())
        assertEquals(CheckOutcome.Failed, checker().checkIfDue())
        assertEquals(2, source.calls)
    }

    @Test
    fun `no release yet is an answer, stored, and nothing to offer`() = runBlocking {
        source.answer = ApiResult.Success(null)
        assertEquals(CheckOutcome.UpToDate, checker().checkIfDue())
        assertEquals(now, store.memory.lastAnswerAt)
        assertEquals(CheckOutcome.Skipped, checker().checkIfDue())
    }

    @Test
    fun `a manual check shows a failure`() = runBlocking {
        source.answer = ApiResult.Failure(ApiFailure.Http(429, null))
        assertEquals(CheckOutcome.Failed, checker().checkNow())
    }

    // --- V5: Later ---

    @Test
    fun `Later hides that version for 7 days`() = runBlocking {
        val checker = checker()
        checker.later(release(11))
        assertEquals(11, store.memory.laterVersionCode)
        assertEquals(now, store.memory.laterAt)
        source.answer = ApiResult.Success(release(11))
        now += 6 * day
        assertEquals(CheckOutcome.Skipped, checker.checkIfDue())
        now += day + hour
        assertEquals(CheckOutcome.Available(release(11)), checker.checkIfDue())
    }

    @Test
    fun `Later does not hide a newer version`() = runBlocking {
        val checker = checker()
        checker.later(release(11))
        now += 2 * day
        source.answer = ApiResult.Success(release(12))
        assertEquals(CheckOutcome.Available(release(12)), checker.checkIfDue())
    }

    @Test
    fun `an answer is stored even when Later holds the dialog back`() = runBlocking {
        val checker = checker()
        checker.later(release(11))
        now += 2 * day
        source.answer = ApiResult.Success(release(11))
        assertEquals(CheckOutcome.Skipped, checker.checkIfDue())
        assertEquals(now, store.memory.lastAnswerAt)
    }

    @Test
    fun `the button shows the release that Later put off`() = runBlocking {
        val checker = checker()
        checker.later(release(11))
        source.answer = ApiResult.Success(release(11))
        assertEquals(CheckOutcome.Available(release(11)), checker.checkNow())
    }

    @Test
    fun `the window of Later is exactly 7 days`() {
        val memory = UpdateMemory(laterVersionCode = 11, laterAt = now)
        assertTrue(UpdatePolicy.isPutOff(release(11), memory, now + 7 * day - 1))
        assertFalse(UpdatePolicy.isPutOff(release(11), memory, now + 7 * day))
        assertFalse(UpdatePolicy.isPutOff(release(12), memory, now))
        assertFalse(UpdatePolicy.isPutOff(release(11), UpdateMemory(), now))
        // The clock was set back: a "Later" from the future holds nothing.
        assertFalse(UpdatePolicy.isPutOff(release(11), memory, now - 1))
    }

    // --- The API: 404 `no-android-release`, the other answers ---

    private val web = MockWebServer().also { it.start() }

    @After
    fun tearDown() = web.close()

    private fun apiSource() = ApiReleaseSource(Network(web.url("/").toString(), FakeSessionStore()).api.app)

    private fun body(code: Int = 12) = """{"download_expires_at":"2026-12-18T12:00:00Z","download_url":"https://r2.example/apk?sig=secret",""" +
        """"min_sdk":26,"notes":"Fixes.","released_at":"2026-12-18T10:00:00Z","sha256":"ab","signing_cert_sha256":"AB:CD",""" +
        """"size_bytes":6600000,"version_code":$code,"version_name":"1.0.$code"}"""

    @Test
    fun `the answer is read and keeps no download URL`() = runBlocking {
        web.enqueue(Fixtures.json(200, body()))
        val result = apiSource().latest()
        assertEquals(ApiResult.Success<ReleaseInfo?>(ReleaseInfo(12, "1.0.12", "Fixes.", 26)), result)
        assertEquals("/app/android", web.takeRequest().url.encodedPath)
    }

    @Test
    fun `404 no-android-release means there is no release`() = runBlocking {
        web.enqueue(Fixtures.problem(404, "no-android-release"))
        assertEquals(ApiResult.Success<ReleaseInfo?>(null), apiSource().latest())
    }

    @Test
    fun `another 404, a 429, a 503 and a broken body are failures`() = runBlocking {
        web.enqueue(Fixtures.problem(404, "not-found"))
        web.enqueue(Fixtures.problem(429, "rate-limited"))
        web.enqueue(Fixtures.problem(503, "release-manifest-invalid"))
        web.enqueue(Fixtures.json(200, "{not json"))
        repeat(4) { assertTrue(apiSource().latest() is ApiResult.Failure) }
    }

    @Test
    fun `no connection is a failure`() = runBlocking {
        val source = apiSource()
        web.close()
        assertEquals(ApiResult.Failure(ApiFailure.Network), source.latest())
    }
}

private class FakeReleaseSource : ReleaseSource {
    var answer: ApiResult<ReleaseInfo?> = ApiResult.Failure(ApiFailure.Network)
    var calls = 0
        private set

    override suspend fun latest(): ApiResult<ReleaseInfo?> {
        calls++
        return answer
    }
}

private class FakeUpdateStore : UpdateStore {
    var memory = UpdateMemory()

    override suspend fun load() = memory
    override suspend fun saveAnswer(at: Long) {
        memory = memory.copy(lastAnswerAt = at)
    }

    override suspend fun saveLater(versionCode: Int, at: Long) {
        memory = memory.copy(laterVersionCode = versionCode, laterAt = at)
    }
}
