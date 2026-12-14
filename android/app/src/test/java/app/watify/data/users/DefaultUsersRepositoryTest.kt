package app.watify.data.users

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.data.recordings.Visibility
import app.watify.fakes.ContentFixtures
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

/** RP27–RP30 (profile, recordings) w docs/mobile-spec.md (createApi bez tokenu). */
class DefaultUsersRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DefaultUsersRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repo = DefaultUsersRepository(createApi(server.url("/").toString(), OkHttpClient()).users)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    @Test
    fun `RP27 profile wysyła GET users id i mapuje profil`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                ContentFixtures.userProfile(
                    id = Fixtures.USER_ID, displayName = "Jan K", createdAt = "2026-11-01T08:00:00Z", recordingCount = 7,
                ),
            ),
        )

        val result = repo.profile(Fixtures.USER_ID)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/users/${Fixtures.USER_ID}", req.url.encodedPath)
        assertEquals(
            ApiResult.Success(
                UserProfile(
                    id = Fixtures.USER_ID,
                    displayName = "Jan K",
                    createdAtMillis = Instant.parse("2026-11-01T08:00:00Z").toEpochMilli(),
                    recordingCount = 7,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP27 profile created_at ze strefą przeliczony na ms od epoki`() = runTest {
        server.enqueue(Fixtures.json(200, ContentFixtures.userProfile(createdAt = "2026-11-01T10:00:00.250+02:00", recordingCount = 0)))

        val profile = (repo.profile(Fixtures.USER_ID) as ApiResult.Success).value

        assertEquals(Instant.parse("2026-11-01T08:00:00.250Z").toEpochMilli(), profile.createdAtMillis)
        assertEquals(0, profile.recordingCount)
    }

    @Test
    fun `RP28 recordings wysyła limit i offset i mapuje stronę`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                Fixtures.recordingPage(
                    items = listOf(
                        ContentFixtures.recordingOut(id = Fixtures.REC_ID, ownerId = Fixtures.USER_ID, visibility = "unlisted"),
                        ContentFixtures.recordingOut(id = Fixtures.REC_ID_2, ownerId = Fixtures.USER_ID, visibility = "public"),
                    ),
                    total = 22, limit = 20, offset = 20,
                ),
            ),
        )

        val result = repo.recordings(Fixtures.USER_ID, 20, 20)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/users/${Fixtures.USER_ID}/recordings", req.url.encodedPath)
        assertEquals("20", req.url.queryParameter("limit"))
        assertEquals("20", req.url.queryParameter("offset"))
        val createdAt = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli()
        fun rec(id: String, visibility: Visibility) = Recording(
            id = id, title = "Demo", authorName = "Ala", durationSeconds = 125.5, sizeBytes = 3,
            createdAtMillis = createdAt, ownerId = Fixtures.USER_ID, visibility = visibility,
        )
        assertEquals(
            ApiResult.Success(
                RecordingPage(
                    items = listOf(rec(Fixtures.REC_ID, Visibility.Unlisted), rec(Fixtures.REC_ID_2, Visibility.Public)),
                    total = 22,
                    offset = 20,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP29 profile 404 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"User not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.profile(Fixtures.USER_ID)

        assertEquals("/users/${Fixtures.USER_ID}", take().url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }

    @Test
    fun `RP29 recordings 404 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"User not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.recordings(Fixtures.USER_ID, 20, 0)

        assertEquals("/users/${Fixtures.USER_ID}/recordings", take().url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }

    @Test
    fun `RP30 profile z id nie-UUID daje 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.profile("x"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `RP30 recordings z id nie-UUID daje 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.recordings("x", 20, 0))
        assertEquals(0, server.requestCount)
    }
}
