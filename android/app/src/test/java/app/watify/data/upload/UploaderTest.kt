package app.watify.data.upload

import app.watify.ui.testing.testString
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.error.ProblemTranslator
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.TracksRepository
import app.watify.data.tracks.Visibility
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import app.watify.ui.testing.FakeTracksRepository
import java.io.ByteArrayInputStream
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One upload through its steps: U3 to U9. Time is virtual, and the clock follows it; [clockShift] moves the
 * clock alone.
 */
class UploaderTest {
    private val server = UploadServer()
    private val store = MemoryJobStore()
    private val storage = ScriptedStorage()
    private val translator = ProblemTranslator { id, args -> testString(id, *args) }

    /** Steps in the order they were made, from the server, the storage and the status reads. */
    private val steps = CopyOnWriteArrayList<String>()
    private val drafts = AtomicInteger()
    private val renewals = AtomicInteger()
    private var clockShift = 0L

    @After
    fun tearDown() = server.stop()

    private inner class StatusReads(private val scope: TestScope, private vararg val statuses: TrackStatus) :
        TracksRepository by FakeTracksRepository() {
        val times = mutableListOf<Long>()

        override suspend fun get(id: String): ApiResult<Track> {
            steps += "GET"
            val status = statuses.getOrElse(times.size) { statuses.last() }
            times += scope.testScheduler.currentTime
            return ApiResult.Success(Track(id = id, title = "Night", ownerId = Fixtures.USER_ID, status = status))
        }

        override suspend fun publish(id: String): ApiResult<Track> {
            steps += "PUBLISH"
            return ApiResult.Failure(ApiFailure.Network)
        }
    }

    private fun TestScope.uploader(
        reads: TracksRepository = StatusReads(this, TrackStatus.Ready),
        files: UploadFiles = UploadFiles { file ->
            val bytes = ByteArray(file.sizeBytes!!.toInt())
            UploadContent(file.mimeType!!, bytes.size.toLong()) { ByteArrayInputStream(bytes) }
        },
    ) = Uploader(
        server.network().api, reads, store, storage, files, translator,
        Clock { NOW + testScheduler.currentTime + clockShift },
    )

    /** Every draft has its own track and its own URLs. */
    private fun draft(request: RecordedRequest): MockResponse {
        val n = drafts.incrementAndGet()
        val wantsCover = request.json().str("cover_content_type") != null
        val cover = """{"expires_at":"$EXPIRES","headers":{"Content-Type":"image/png"},"method":"PUT","url":"http://storage/cover$n"}"""
        return Fixtures.json(
            201,
            """{"cover_upload":${if (wantsCover) cover else "null"},"track":${track(n, "draft")},""" +
                """"upload":{"expires_at":"$EXPIRES","headers":{"Content-Type":"audio/mpeg","x-sig":"s"},""" +
                """"method":"PUT","url":"http://storage/audio$n"}}""",
        )
    }

    /** New URLs for the same track; a cover URL only when it is asked for. */
    private fun renewed(request: RecordedRequest): MockResponse {
        val n = drafts.get()
        val r = renewals.incrementAndGet()
        val wantsCover = request.json().str("cover_content_type") != null
        val cover = """{"expires_at":"$RENEWED_EXPIRES","headers":{"Content-Type":"image/png"},"method":"PUT","url":"http://storage/cover$n-r$r"}"""
        return Fixtures.json(
            200,
            """{"cover_upload":${if (wantsCover) cover else "null"},"track":${track(n, "draft")},""" +
                """"upload":{"expires_at":"$RENEWED_EXPIRES","headers":{"Content-Type":"audio/mpeg"},""" +
                """"method":"PUT","url":"http://storage/audio$n-r$r"}}""",
        )
    }

    private fun trackId(n: Int) = "33333333-3333-4333-8333-00000000000$n"

    private fun track(n: Int, status: String) =
        Fixtures.track(id = trackId(n), title = "Night", ownerId = Fixtures.USER_ID, status = status)

    /** The API as it should work, unless [instead] has an answer. */
    private fun api(instead: (RecordedRequest) -> MockResponse? = { null }) {
        server.answer = { request ->
            steps += request.route
            instead(request) ?: when {
                request.route == "POST /tracks" -> draft(request)
                request.url.encodedPath.endsWith("/renew-upload") -> renewed(request)
                request.url.encodedPath.endsWith("/complete") -> Fixtures.json(200, track(drafts.get(), "uploaded"))
                else -> Fixtures.empty(404)
            }
        }
    }

    private fun draftCalls() = server.calls("POST", "/tracks").size

    private fun renewCalls(n: Int = 1) = server.calls("POST", "/tracks/${trackId(n)}/renew-upload")

    private suspend fun retryable(id: String = "job1") = store.update(id) { it.copy(stage = UploadStage.Waiting, message = null) }

    @Test
    fun `the steps go in order and nothing is published`() = runTest {
        api()
        store.put(job(cover = COVER))
        assertEquals(Uploader.Outcome.Finished, uploader().run("job1"))
        assertEquals(
            listOf("POST /tracks", "PUT http://storage/cover1", "PUT http://storage/audio1", "POST /tracks/${trackId(1)}/complete", "GET"),
            steps.toList(),
        )
        val done = store.get("job1")!!
        assertEquals(UploadStage.Ready, done.stage)
        assertEquals(trackId(1), done.trackId)
        val sent = server.calls("POST", "/tracks").single().json()
        assertEquals("Night", sent.str("title"))
        assertEquals("audio/mpeg", sent.str("content_type"))
        assertEquals("image/png", sent.str("cover_content_type"))
        assertEquals("About", sent.str("description"))
        assertEquals("private", sent.str("visibility"))
        assertFalse(sent["publish_when_ready"]?.jsonPrimitive?.boolean ?: false)
        assertEquals(listOf("a", "b"), sent.getValue("tags").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `the server is asked to publish, and then the upload says so`() = runTest {
        api()
        store.put(job().let { it.copy(form = it.form.copy(publishWhenReady = true)) })
        uploader(StatusReads(this, TrackStatus.Processing, TrackStatus.Published)).run("job1")
        assertEquals(true, server.calls("POST", "/tracks").single().json()["publish_when_ready"]?.jsonPrimitive?.boolean)
        assertEquals(UploadStage.Published, store.get("job1")?.stage)
        assertFalse("PUBLISH" in steps)
    }

    @Test
    fun `a published upload that runs again stays published`() = runTest {
        api()
        store.put(job().let { it.copy(form = it.form.copy(publishWhenReady = true)) })
        val uploader = uploader(StatusReads(this, TrackStatus.Published))
        uploader.run("job1")
        steps.clear()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertTrue("$steps", steps.isEmpty())
        assertEquals(UploadStage.Published, store.get("job1")?.stage)
    }

    @Test
    fun `without a cover only the audio is sent, with the headers of the answer`() = runTest {
        api()
        store.put(job())
        uploader().run("job1")
        assertNull(server.calls("POST", "/tracks").single().json().str("cover_content_type"))
        assertEquals(
            listOf(PresignedPut("http://storage/audio1", mapOf("Content-Type" to "audio/mpeg", "x-sig" to "s"))),
            storage.targets.toList(),
        )
    }

    @Test
    fun `the status is read after growing waits`() = runTest {
        var completedAt = -1L
        api { if (it.url.encodedPath.endsWith("/complete")) completedAt = testScheduler.currentTime; null }
        store.put(job())
        val processing = TrackStatus.Processing
        val reads = StatusReads(this, TrackStatus.Uploaded, processing, processing, processing, processing, processing, TrackStatus.Ready)
        uploader(reads).run("job1")
        val waits = (listOf(completedAt) + reads.times).zipWithNext { a, b -> b - a }
        assertEquals(listOf(1_000L, 1_500L, 2_250L, 3_375L, 5_000L, 5_000L, 5_000L), waits)
        assertEquals(UploadStage.Ready, store.get("job1")?.stage)
    }

    @Test
    fun `the status is read for at most ten minutes`() = runTest {
        api()
        store.put(job())
        val reads = StatusReads(this, TrackStatus.Processing)
        uploader(reads).run("job1")
        assertTrue("${reads.times.last()}", reads.times.last() in 590_000L..605_000L)
    }

    @Test
    fun `every settled status ends the reading`() = runTest {
        api()
        for (status in TrackStatus.entries.filter { it.isSettled }) {
            store.put(job())
            val reads = StatusReads(this, status)
            assertEquals("$status", Uploader.Outcome.Finished, uploader(reads).run("job1"))
            assertEquals("$status", 1, reads.times.size)
        }
    }

    @Test
    fun `a rejected or failed track is a failed upload`() = runTest {
        api()
        for (status in listOf(TrackStatus.Rejected, TrackStatus.Failed)) {
            store.put(job())
            uploader(StatusReads(this, status)).run("job1")
            assertEquals("$status", UploadStage.Failed, store.get("job1")?.stage)
        }
    }

    @Test
    fun `answers that may change are tried again later`() = runTest {
        for (status in listOf(408, 429, 500, 503)) {
            api { Fixtures.empty(status) }
            store.put(job())
            assertEquals("$status", Uploader.Outcome.Retry, uploader().run("job1"))
            assertNotEquals("$status", UploadStage.Failed, store.get("job1")?.stage)
        }
    }

    @Test
    fun `a reached quota ends the upload with its message`() = runTest {
        api { Fixtures.problem(429, "upload-quota-exceeded") }
        store.put(job())
        assertEquals(Uploader.Outcome.Finished, uploader().run("job1"))
        assertEquals(UploadStage.Failed, store.get("job1")?.stage)
        assertEquals(testString(ProblemTranslator.BY_TYPE.getValue("upload-quota-exceeded")), store.get("job1")?.message)
    }

    @Test
    fun `another refusal ends the upload with its message`() = runTest {
        api { if (it.url.encodedPath.endsWith("/complete")) Fixtures.problem(422, "upload-not-audio") else null }
        store.put(job())
        assertEquals(Uploader.Outcome.Finished, uploader().run("job1"))
        assertEquals(UploadStage.Failed, store.get("job1")?.stage)
        assertEquals(testString(ProblemTranslator.BY_TYPE.getValue("upload-not-audio")), store.get("job1")?.message)
    }

    @Test
    fun `missing terms are asked for and the same form goes on`() = runTest {
        api { if (it.route == "POST /tracks" && draftCalls() == 1) Fixtures.problem(403, "terms-not-accepted") else null }
        store.put(job())
        val uploader = uploader()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertEquals(UploadStage.NeedsTerms, store.get("job1")?.stage)
        assertEquals(job().form, store.get("job1")?.form)
        retryable()
        uploader.run("job1")
        assertEquals(UploadStage.Ready, store.get("job1")?.stage)
        assertEquals("Night", server.calls("POST", "/tracks").last().json().str("title"))
    }

    @Test
    fun `a retry before the end of the URL uses the same draft and does not send the cover again`() = runTest {
        api()
        store.put(job(cover = COVER))
        storage.failOnce = "http://storage/audio1" to ApiFailure.Network
        val uploader = uploader()
        assertEquals(Uploader.Outcome.Retry, uploader.run("job1"))
        retryable()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertEquals(1, draftCalls())
        assertEquals(
            listOf("http://storage/cover1", "http://storage/audio1", "http://storage/audio1"),
            storage.targets.map { it.url },
        )
    }

    @Test
    fun `a retry after the end of the URL renews it for the same draft`() = runTest {
        api()
        store.put(job())
        storage.failOnce = "http://storage/audio1" to ApiFailure.Network
        val uploader = uploader()
        uploader.run("job1")
        clockShift = 2 * 60 * 60 * 1000L
        retryable()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertEquals(1, draftCalls())
        assertEquals("audio/mpeg", renewCalls().single().json().str("content_type"))
        assertEquals(listOf("http://storage/audio1", "http://storage/audio1-r1"), storage.targets.map { it.url })
        assertEquals(trackId(1), store.get("job1")?.trackId)
        assertEquals(UploadStage.Ready, store.get("job1")?.stage)
    }

    @Test
    fun `a renewal asks for a cover URL only while the cover is not sent`() = runTest {
        api()
        store.put(job(cover = COVER))
        storage.failOnce = "http://storage/cover1" to ApiFailure.Network
        val uploader = uploader()
        uploader.run("job1")
        clockShift = 2 * 60 * 60 * 1000L
        retryable()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertEquals("image/png", renewCalls().single().json().str("cover_content_type"))
        assertEquals(
            listOf("http://storage/cover1", "http://storage/cover1-r1", "http://storage/audio1-r1"),
            storage.targets.map { it.url },
        )

        steps.clear()
        storage.targets.clear()
        store.put(job(cover = COVER))
        storage.failOnce = "http://storage/audio2" to ApiFailure.Network
        uploader.run("job1")
        clockShift = 4 * 60 * 60 * 1000L
        retryable()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertNull(renewCalls(2).single().json().str("cover_content_type"))
        assertEquals(
            listOf("http://storage/cover2", "http://storage/audio2", "http://storage/audio2-r2"),
            storage.targets.map { it.url },
        )
        assertEquals(2, draftCalls())
    }

    @Test
    fun `a used or expired link at the storage is renewed on the next run`() = runTest {
        api()
        store.put(job())
        storage.failOnce = "http://storage/audio1" to ApiFailure.Http(403, null)
        val uploader = uploader()
        assertEquals(Uploader.Outcome.Retry, uploader.run("job1"))
        assertEquals(UploadStage.Waiting, store.get("job1")?.stage)
        assertEquals(trackId(1), store.get("job1")?.trackId)
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertEquals(1, draftCalls())
        assertEquals(1, renewCalls().size)
        assertEquals("http://storage/audio1-r1", storage.targets.last().url)
        assertEquals(UploadStage.Ready, store.get("job1")?.stage)
    }

    @Test
    fun `an expired or missing upload is renewed for the same draft`() = runTest {
        for (problem in listOf(410 to "upload-url-expired", 409 to "upload-not-found")) {
            var refuse = true
            api {
                if (refuse && it.url.encodedPath.endsWith("/complete")) {
                    refuse = false
                    Fixtures.problem(problem.first, problem.second)
                } else {
                    null
                }
            }
            store.put(job())
            val uploader = uploader()
            assertEquals("$problem", Uploader.Outcome.Retry, uploader.run("job1"))
            steps.clear()
            storage.targets.clear()
            retryable()
            assertEquals("$problem", Uploader.Outcome.Finished, uploader.run("job1"))
            assertEquals("$problem", "POST /tracks/${trackId(drafts.get())}/renew-upload", steps.first())
            assertEquals("$problem", 1, storage.targets.size)
            assertEquals("$problem", UploadStage.Ready, store.get("job1")?.stage)
        }
        assertEquals(2, draftCalls())
    }

    @Test
    fun `a draft that is too old or gone is replaced by a new one`() = runTest {
        for (refusal in listOf(Fixtures.problem(410, "upload-draft-expired"), Fixtures.empty(404))) {
            api { if (it.url.encodedPath.endsWith("/renew-upload")) refusal else null }
            store.put(job())
            storage.failOnce = "http://storage/audio${drafts.get() + 1}" to ApiFailure.Http(403, null)
            val uploader = uploader()
            val before = draftCalls()
            uploader.run("job1")
            assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
            assertEquals(before + 2, draftCalls())
            assertEquals(trackId(drafts.get()), store.get("job1")?.trackId)
            assertEquals("http://storage/audio${drafts.get()}", storage.targets.last().url)
            assertEquals(UploadStage.Ready, store.get("job1")?.stage)
        }
    }

    @Test
    fun `an upload that has already ended is not started again`() = runTest {
        api { if (it.url.encodedPath.endsWith("/renew-upload")) Fixtures.problem(409, "illegal-transition") else null }
        store.put(job())
        storage.failOnce = "http://storage/audio1" to ApiFailure.Http(403, null)
        val uploader = uploader()
        uploader.run("job1")
        steps.clear()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertEquals(listOf("POST /tracks/${trackId(1)}/renew-upload", "GET"), steps.toList())
        assertEquals(1, draftCalls())
        assertEquals(UploadStage.Ready, store.get("job1")?.stage)
    }

    @Test
    fun `a temporary failure of the renewal is tried again later`() = runTest {
        api { if (it.url.encodedPath.endsWith("/renew-upload")) Fixtures.empty(503) else null }
        store.put(job())
        storage.failOnce = "http://storage/audio1" to ApiFailure.Http(403, null)
        val uploader = uploader()
        uploader.run("job1")
        assertEquals(Uploader.Outcome.Retry, uploader.run("job1"))
        assertEquals(trackId(1), store.get("job1")?.trackId)
        assertEquals(1, draftCalls())
    }

    @Test
    fun `audio that was sent is not sent again`() = runTest {
        var refuse = true
        api { if (refuse && it.url.encodedPath.endsWith("/complete")) Fixtures.empty(503) else null }
        store.put(job())
        val uploader = uploader()
        assertEquals(Uploader.Outcome.Retry, uploader.run("job1"))
        refuse = false
        retryable()
        assertEquals(Uploader.Outcome.Finished, uploader.run("job1"))
        assertEquals(1, draftCalls())
        assertEquals(1, storage.targets.size)
        assertEquals(UploadStage.Ready, store.get("job1")?.stage)
    }

    @Test
    fun `a file that is gone fails with its own message`() = runTest {
        api()
        store.put(job())
        assertEquals(Uploader.Outcome.Finished, uploader(files = UploadFiles { null }).run("job1"))
        assertEquals(UploadStage.Failed, store.get("job1")?.stage)
        assertEquals("The file cannot be read any more. Pick it again.", store.get("job1")?.message)
    }

    @Test
    fun `an upload dismissed while it runs does not come back`() = runTest {
        api()
        store.put(job())
        storage.whileSending = { store.remove("job1") }
        uploader().run("job1")
        assertNull(store.get("job1"))
    }

    private fun job(cover: PickedFile? = null) = UploadJob(
        id = "job1",
        form = UploadForm("Night", AUDIO, cover, "About", listOf("a", "b"), Visibility.Private),
        userId = Fixtures.USER_ID,
    )

    private inner class ScriptedStorage : StoragePut {
        val targets = CopyOnWriteArrayList<PresignedPut>()
        var failOnce: Pair<String, ApiFailure>? = null
        var whileSending: suspend ((Long) -> Unit) -> Unit = {}

        override suspend fun put(target: PresignedPut, content: UploadContent, onSent: (bytes: Long) -> Unit): ApiResult<Unit> {
            steps += "PUT ${target.url}"
            targets += target
            failOnce?.takeIf { it.first == target.url }?.let {
                failOnce = null
                return ApiResult.Failure(it.second)
            }
            whileSending(onSent)
            return ApiResult.Success(Unit)
        }
    }

    private class MemoryJobStore : UploadJobStore {
        override val jobs = MutableStateFlow<List<UploadJob>>(emptyList())
        override suspend fun get(id: String) = jobs.value.find { it.id == id }
        override suspend fun put(job: UploadJob) { jobs.value = jobs.value.filter { it.id != job.id } + job }
        override suspend fun update(id: String, change: (UploadJob) -> UploadJob): UploadJob? {
            val changed = change(get(id) ?: return null)
            jobs.value = jobs.value.map { if (it.id == id) changed else it }
            return changed
        }
        override suspend fun remove(id: String) { jobs.value = jobs.value.filter { it.id != id } }
    }

    private companion object {
        val NOW = Instant.parse("2026-11-20T10:00:00Z").toEpochMilli()
        const val EXPIRES = "2026-11-20T11:00:00Z"
        const val RENEWED_EXPIRES = "2026-11-20T23:00:00Z"
        val AUDIO = PickedFile("content://a", "night.mp3", 1_000, "audio/mpeg")
        val COVER = PickedFile("content://c", "night.png", 100, "image/png")
    }
}

/** Answers by path and remembers every request. */
private class UploadServer : Dispatcher() {
    val seen = CopyOnWriteArrayList<RecordedRequest>()

    @Volatile
    var answer: (RecordedRequest) -> MockResponse = { Fixtures.empty(404) }
    val web = MockWebServer().also {
        it.dispatcher = this
        it.start()
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        seen += request
        return answer(request)
    }

    fun network(store: SessionStore = FakeSessionStore()) = Network(web.url("/").toString(), store)
    fun calls(method: String, path: String) = seen.filter { it.route == "$method $path" }
    fun stop() = web.close()
}

private val RecordedRequest.route: String get() = "$method ${url.encodedPath}"
private fun RecordedRequest.json(): JsonObject = Json.parseToJsonElement(body?.utf8().orEmpty()).jsonObject
private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
