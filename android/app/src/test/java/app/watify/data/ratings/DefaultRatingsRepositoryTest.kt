package app.watify.data.ratings

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

/** RP11–RP14 i RP19 (rate) w docs/mobile-spec.md (createApi bez tokenu). */
class DefaultRatingsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DefaultRatingsRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repo = DefaultRatingsRepository(createApi(server.url("/").toString(), OkHttpClient()).ratings)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    private fun bodyJson(req: RecordedRequest): JsonObject =
        Json.parseToJsonElement(requireNotNull(req.body) { "brak treści" }.utf8()).jsonObject

    private val ratingOut = """{"my_rating":4.5,"rating_average":4.25,"rating_count":4}"""

    @Test
    fun `RP11 rate wysyła value jako liczbę JSON i mapuje RatingOut`() = runTest {
        server.enqueue(Fixtures.json(200, ratingOut))

        val result = repo.rate(Fixtures.REC_ID, 4.5)

        val req = take()
        assertEquals("PUT", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}/rating", req.url.encodedPath)
        val body = bodyJson(req)
        val value = body["value"] as JsonPrimitive
        assertFalse("value nie może być napisem: $body", value.isString)
        assertEquals(4.5, value.double, 0.0)
        assertEquals(setOf("value"), body.keys)
        assertEquals(ApiResult.Success(RatingStats(myRating = 4.5, ratingAverage = 4.25, ratingCount = 4)), result)
    }

    @Test
    fun `RP12 rate 3,0 wysyła liczbę równą 3`() = runTest {
        server.enqueue(Fixtures.json(200, """{"my_rating":3.0,"rating_average":3.0,"rating_count":1}"""))

        repo.rate(Fixtures.REC_ID, 3.0)

        val value = bodyJson(take())["value"] as JsonPrimitive
        assertFalse("value nie może być napisem", value.isString)
        assertTrue("value = ${value.content}", value.content == "3" || value.content == "3.0")
        assertEquals(3.0, value.double, 0.0)
    }

    @Test
    fun `RP13 rate 401 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"Not authenticated"}"""
        server.enqueue(Fixtures.json(401, body))
        assertEquals(ApiResult.Failure(ApiFailure.Http(401, body)), repo.rate(Fixtures.REC_ID, 3.0))
    }

    @Test
    fun `RP13 rate 422 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":[{"type":"multiple_of","loc":["body","value"],"msg":"x","input":0.4,"ctx":{"multiple_of":0.5}}]}"""
        server.enqueue(Fixtures.json(422, body))
        assertEquals(ApiResult.Failure(ApiFailure.Http(422, body)), repo.rate(Fixtures.REC_ID, 3.0))
    }

    @Test
    fun `RP14 top wysyła limit i offset i mapuje elementy rankingu`() = runTest {
        val items = listOf(
            Fixtures.recordingOut(
                id = Fixtures.REC_ID, title = "Pierwsze", ownerName = "Ala",
                ratingAverage = "4.25", ratingCount = 4, likeCount = 2, commentCount = 7,
                myRating = "3.5", likedByMe = "true", extra = """"score":4.222222222222222""",
            ),
            Fixtures.recordingOut(
                id = Fixtures.REC_ID_2, title = "Drugie", ownerName = "Olek", duration = "3", sizeBytes = 1024,
                ratingAverage = "5.0", ratingCount = 1, extra = """"score":4.166666666666667""",
            ),
        )
        server.enqueue(
            Fixtures.json(
                200,
                """{"items":[${items.joinToString(",")}],"total":42,"limit":20,"offset":40}""",
            ),
        )

        val result = repo.top(20, 40)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/recordings/top", req.url.encodedPath)
        assertEquals("20", req.url.queryParameter("limit"))
        assertEquals("40", req.url.queryParameter("offset"))
        val created = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli()
        assertEquals(
            ApiResult.Success(
                RecordingPage(
                    items = listOf(
                        Recording(
                            id = Fixtures.REC_ID, title = "Pierwsze", authorName = "Ala", durationSeconds = 125.5,
                            sizeBytes = 3, createdAtMillis = created, ownerId = Fixtures.OWNER_ID,
                            ratingAverage = 4.25, ratingCount = 4, likeCount = 2, commentCount = 7,
                            myRating = 3.5, likedByMe = true,
                        ),
                        Recording(
                            id = Fixtures.REC_ID_2, title = "Drugie", authorName = "Olek", durationSeconds = 3.0,
                            sizeBytes = 1024, createdAtMillis = created, ownerId = Fixtures.OWNER_ID,
                            ratingAverage = 5.0, ratingCount = 1, likeCount = 0, commentCount = 0,
                            myRating = null, likedByMe = null,
                        ),
                    ),
                    total = 42,
                    offset = 40,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP19 rate z id nie-UUID daje 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.rate("x", 3.0))
        assertEquals(0, server.requestCount)
    }
}
