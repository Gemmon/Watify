package app.watify.data.recordings

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.WatifyApi
import app.watify.core.network.createApi
import app.watify.data.ratings.DefaultRatingsRepository
import app.watify.fakes.ContentFixtures
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

/** RP20–RP26 i RP30 (nagrania) w docs/mobile-spec.md (createApi bez tokenu). */
class DefaultRecordingsRepositoryContentTest {
    private lateinit var server: MockWebServer
    private lateinit var api: WatifyApi
    private lateinit var repo: DefaultRecordingsRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = createApi(server.url("/").toString(), OkHttpClient())
        repo = DefaultRecordingsRepository(api.recordings)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    private fun bodyJson(req: RecordedRequest): JsonObject =
        Json.parseToJsonElement(requireNotNull(req.body) { "brak treści" }.utf8()).jsonObject

    private val createdAt = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli()

    /** Oczekiwany wynik mapowania [ContentFixtures.recordingOut]. */
    private fun expected(
        id: String = Fixtures.REC_ID,
        title: String = "Demo",
        ownerId: String = ContentFixtures.OWNER_ID_2,
        visibility: Visibility = Visibility.Public,
    ) = Recording(
        id = id, title = title, authorName = "Ala", durationSeconds = 125.5, sizeBytes = 3,
        createdAtMillis = createdAt, ownerId = ownerId, visibility = visibility,
    )

    // --- RP20: ownerId i visibility w list / get / top ---

    @Test
    fun `RP20 list mapuje ownerId i visibility unlisted oraz public`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingPage(
                    items = listOf(
                        ContentFixtures.recordingOut(id = Fixtures.REC_ID, visibility = "unlisted"),
                        ContentFixtures.recordingOut(id = Fixtures.REC_ID_2, ownerId = Fixtures.OWNER_ID, visibility = "public"),
                    ),
                    total = 2,
                ),
            ),
        )

        val page = (repo.list(20, 0) as ApiResult.Success).value

        assertEquals(ContentFixtures.OWNER_ID_2, page.items[0].ownerId)
        assertEquals(Visibility.Unlisted, page.items[0].visibility)
        assertEquals(Fixtures.OWNER_ID, page.items[1].ownerId)
        assertEquals(Visibility.Public, page.items[1].visibility)
    }

    @Test
    fun `RP20 get mapuje ownerId i visibility unlisted`() = runTest {
        server.enqueue(Fixtures.json(200, ContentFixtures.recordingOut(visibility = "unlisted")))

        val result = repo.get(Fixtures.REC_ID)

        assertEquals(ApiResult.Success(expected(visibility = Visibility.Unlisted)), result)
    }

    @Test
    fun `RP20 get mapuje ownerId i visibility public`() = runTest {
        server.enqueue(Fixtures.json(200, ContentFixtures.recordingOut(visibility = "public")))

        val result = repo.get(Fixtures.REC_ID)

        assertEquals(ApiResult.Success(expected(visibility = Visibility.Public)), result)
    }

    @Test
    fun `RP20 top mapuje ownerId i visibility unlisted oraz public`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingPage(
                    items = listOf(
                        ContentFixtures.recordingOut(id = Fixtures.REC_ID, visibility = "unlisted", extra = """"score":4.2"""),
                        ContentFixtures.recordingOut(
                            id = Fixtures.REC_ID_2, ownerId = Fixtures.OWNER_ID, visibility = "public", extra = """"score":4.1""",
                        ),
                    ),
                    total = 2,
                ),
            ),
        )

        val page = (DefaultRatingsRepository(api.ratings).top(20, 0) as ApiResult.Success).value

        assertEquals(ContentFixtures.OWNER_ID_2, page.items[0].ownerId)
        assertEquals(Visibility.Unlisted, page.items[0].visibility)
        assertEquals(Fixtures.OWNER_ID, page.items[1].ownerId)
        assertEquals(Visibility.Public, page.items[1].visibility)
    }

    // --- RP21–RP22: search ---

    @Test
    fun `RP21 search wysyła q, limit i offset i mapuje stronę`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingPage(
                    items = listOf(
                        ContentFixtures.recordingOut(id = Fixtures.REC_ID, title = "Jazz nocą"),
                        ContentFixtures.recordingOut(id = Fixtures.REC_ID_2, title = "Jazz rano", visibility = "unlisted"),
                    ),
                    total = 43, limit = 20, offset = 40,
                ),
            ),
        )

        val result = repo.search("jazz", 20, 40)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/recordings", req.url.encodedPath)
        assertEquals("jazz", req.url.queryParameter("q"))
        assertEquals("20", req.url.queryParameter("limit"))
        assertEquals("40", req.url.queryParameter("offset"))
        assertEquals(
            ApiResult.Success(
                RecordingPage(
                    items = listOf(
                        expected(id = Fixtures.REC_ID, title = "Jazz nocą"),
                        expected(id = Fixtures.REC_ID_2, title = "Jazz rano", visibility = Visibility.Unlisted),
                    ),
                    total = 43,
                    offset = 40,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP21 search 4xx zwraca Failure z treścią`() = runTest {
        val body = """{"detail":[]}"""
        server.enqueue(Fixtures.json(422, body))

        assertEquals(ApiResult.Failure(ApiFailure.Http(422, body)), repo.search("jazz", 20, 0))
    }

    @Test
    fun `RP22 search koduje frazę w adresie`() = runTest {
        server.enqueue(Fixtures.json(200, Fixtures.recordingPage(items = emptyList(), total = 0)))

        repo.search("50% Ż&a", 20, 0)

        val req = take()
        assertEquals("/recordings", req.url.encodedPath)
        assertEquals(listOf("50% Ż&a"), req.url.queryParameterValues("q"))
        assertEquals("0", req.url.queryParameter("offset"))
        assertEquals(setOf("q", "limit", "offset"), req.url.queryParameterNames)
    }

    // --- RP23–RP25: update ---

    @Test
    fun `RP23 update wysyła PATCH z tytułem i widocznością i mapuje wynik`() = runTest {
        server.enqueue(Fixtures.json(200, ContentFixtures.recordingOut(title = "Nowy", visibility = "unlisted")))

        val result = repo.update(Fixtures.REC_ID, "Nowy", Visibility.Unlisted)

        val req = take()
        assertEquals("PATCH", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}", req.url.encodedPath)
        val body = bodyJson(req)
        assertEquals(JsonPrimitive("Nowy"), body["title"])
        assertEquals(JsonPrimitive("unlisted"), body["visibility"])
        assertEquals(ApiResult.Success(expected(title = "Nowy", visibility = Visibility.Unlisted)), result)
    }

    @Test
    fun `RP24 update bez tytułu pomija title albo wysyła null`() = runTest {
        server.enqueue(Fixtures.json(200, ContentFixtures.recordingOut()))

        repo.update(Fixtures.REC_ID, null, Visibility.Public)

        val body = bodyJson(take())
        assertTrue("title = ${body["title"]}", !body.containsKey("title") || body["title"] == JsonNull)
        assertEquals(JsonPrimitive("public"), body["visibility"])
    }

    @Test
    fun `RP24 update bez widoczności pomija visibility albo wysyła null`() = runTest {
        server.enqueue(Fixtures.json(200, ContentFixtures.recordingOut(title = "T")))

        repo.update(Fixtures.REC_ID, "T", null)

        val body = bodyJson(take())
        assertTrue("visibility = ${body["visibility"]}", !body.containsKey("visibility") || body["visibility"] == JsonNull)
        assertEquals(JsonPrimitive("T"), body["title"])
    }

    @Test
    fun `RP25 update 403 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"You can only edit your own recordings"}"""
        server.enqueue(Fixtures.json(403, body))

        assertEquals(ApiResult.Failure(ApiFailure.Http(403, body)), repo.update(Fixtures.REC_ID, "Nowy", null))
    }

    @Test
    fun `RP25 update 422 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":[{"type":"string_too_short","loc":["body","title"],"msg":"x","input":"","ctx":{"min_length":1}}]}"""
        server.enqueue(Fixtures.json(422, body))

        assertEquals(ApiResult.Failure(ApiFailure.Http(422, body)), repo.update(Fixtures.REC_ID, " ", null))
    }

    // --- RP26: delete ---

    @Test
    fun `RP26 delete 204 daje Success Unit`() = runTest {
        server.enqueue(Fixtures.empty(204))

        val result = repo.delete(Fixtures.REC_ID)

        val req = take()
        assertEquals("DELETE", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}", req.url.encodedPath)
        assertEquals(ApiResult.Success(Unit), result)
    }

    @Test
    fun `RP26 delete 403 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"You can only delete your own recordings"}"""
        server.enqueue(Fixtures.json(403, body))

        val result = repo.delete(Fixtures.REC_ID)

        assertEquals("DELETE", take().method)
        assertEquals(ApiResult.Failure(ApiFailure.Http(403, body)), result)
    }

    @Test
    fun `RP26 delete 404 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"Recording not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.delete(Fixtures.REC_ID)

        assertEquals("DELETE", take().method)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }

    // --- RP30: id nie-UUID ---

    @Test
    fun `RP30 update z id nie-UUID daje 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.update("x", "a", null))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `RP30 delete z id nie-UUID daje 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.delete("x"))
        assertEquals(0, server.requestCount)
    }
}
