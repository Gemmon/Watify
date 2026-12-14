package app.watify.data.recordings

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

/** RP1–RP4 i RP10 w docs/mobile-spec.md (createApi bez tokenu). */
class DefaultRecordingsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DefaultRecordingsRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repo = DefaultRecordingsRepository(createApi(server.url("/").toString(), OkHttpClient()).recordings)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    @Test
    fun `RP1 list wysyła limit i offset i mapuje elementy`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingPage(
                    items = listOf(
                        Fixtures.recordingOut(
                            id = Fixtures.REC_ID, title = "Pierwsze", sizeBytes = 126353408, duration = "125.5",
                            ownerName = "Ala", createdAt = "2026-11-20T10:15:30Z",
                        ),
                        Fixtures.recordingOut(
                            id = Fixtures.REC_ID_2, title = "Drugie", sizeBytes = 1024, duration = "3",
                            ownerName = "Olek", createdAt = "2026-11-20T12:15:30.250+02:00",
                        ),
                    ),
                    total = 45, limit = 20, offset = 40,
                ),
            ),
        )

        val result = repo.list(20, 40)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/recordings", req.url.encodedPath)
        assertEquals("20", req.url.queryParameter("limit"))
        assertEquals("40", req.url.queryParameter("offset"))
        assertEquals(
            ApiResult.Success(
                RecordingPage(
                    items = listOf(
                        Recording(
                            id = Fixtures.REC_ID, title = "Pierwsze", authorName = "Ala", durationSeconds = 125.5,
                            sizeBytes = 126353408, createdAtMillis = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli(), ownerId = Fixtures.OWNER_ID,
                        ),
                        Recording(
                            id = Fixtures.REC_ID_2, title = "Drugie", authorName = "Olek", durationSeconds = 3.0,
                            sizeBytes = 1024, createdAtMillis = Instant.parse("2026-11-20T10:15:30.250Z").toEpochMilli(), ownerId = Fixtures.OWNER_ID,
                        ),
                    ),
                    total = 45,
                    offset = 40,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP2 get 404 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"Recording not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.get(Fixtures.REC_ID)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}", req.url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }

    @Test
    fun `RP2 get 200 mapuje nagranie`() = runTest {
        server.enqueue(Fixtures.json(200, Fixtures.recordingOut(title = "Demo", ownerName = "Ala")))

        val result = repo.get(Fixtures.REC_ID)

        assertEquals("/recordings/${Fixtures.REC_ID}", take().url.encodedPath)
        assertEquals(
            ApiResult.Success(
                Recording(
                    id = Fixtures.REC_ID, title = "Demo", authorName = "Ala", durationSeconds = 125.5, sizeBytes = 3,
                    createdAtMillis = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli(), ownerId = Fixtures.OWNER_ID,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP3 get z id nie-UUID daje 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.get("nie-uuid"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `RP3 streamLink z id nie-UUID daje 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.streamLink("nie-uuid"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `RP4 streamLink zwraca url i czas wygaśnięcia`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                """{"url":"https://s3.example.com/rec.mp3?X-Amz-Signature=abc","expires_at":"2026-11-24T12:15:00Z"}""",
            ),
        )

        val result = repo.streamLink(Fixtures.REC_ID)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}/stream", req.url.encodedPath)
        assertEquals(
            ApiResult.Success(
                StreamLink(
                    url = "https://s3.example.com/rec.mp3?X-Amz-Signature=abc",
                    expiresAtMillis = Instant.parse("2026-11-24T12:15:00Z").toEpochMilli(),
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP10 pola społeczności mapowane 1 do 1`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingOut(
                    ratingAverage = "4.25", ratingCount = 4, likeCount = 2, commentCount = 7,
                    myRating = "3.5", likedByMe = "true",
                ),
            ),
        )

        val result = repo.get(Fixtures.REC_ID)

        val rec = (result as ApiResult.Success).value
        assertEquals(4.25, rec.ratingAverage!!, 0.0)
        assertEquals(4, rec.ratingCount)
        assertEquals(2, rec.likeCount)
        assertEquals(7, rec.commentCount)
        assertEquals(3.5, rec.myRating!!, 0.0)
        assertEquals(true, rec.likedByMe)
    }

    @Test
    fun `RP10 pola społeczności null mapowane na null`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingPage(
                    items = listOf(
                        Fixtures.recordingOut(
                            ratingAverage = "null", ratingCount = 0, likeCount = 0, commentCount = 0,
                            myRating = "null", likedByMe = "null",
                        ),
                        Fixtures.recordingOut(
                            id = Fixtures.REC_ID_2, ratingAverage = "5.0", ratingCount = 1, likeCount = 3,
                            commentCount = 1, myRating = "null", likedByMe = "false",
                        ),
                    ),
                    total = 2,
                ),
            ),
        )

        val page = (repo.list(20, 0) as ApiResult.Success).value

        val guest = page.items[0]
        assertEquals(null, guest.ratingAverage)
        assertEquals(0, guest.ratingCount)
        assertEquals(0, guest.likeCount)
        assertEquals(0, guest.commentCount)
        assertEquals(null, guest.myRating)
        assertEquals(null, guest.likedByMe)

        val second = page.items[1]
        assertEquals(5.0, second.ratingAverage!!, 0.0)
        assertEquals(1, second.ratingCount)
        assertEquals(3, second.likeCount)
        assertEquals(1, second.commentCount)
        assertEquals(null, second.myRating)
        assertEquals(false, second.likedByMe)
    }
}
