package app.watify.data.social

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
import java.util.concurrent.TimeUnit

/** RP15 i RP19 (like/unlike) w docs/mobile-spec.md (createApi bez tokenu). */
class DefaultLikesRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DefaultLikesRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repo = DefaultLikesRepository(createApi(server.url("/").toString(), OkHttpClient()).likes)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    @Test
    fun `RP15 like wysyła PUT i mapuje LikeOut`() = runTest {
        server.enqueue(Fixtures.json(200, """{"liked_by_me":true,"like_count":3}"""))

        val result = repo.like(Fixtures.REC_ID)

        val req = take()
        assertEquals("PUT", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}/like", req.url.encodedPath)
        assertEquals(ApiResult.Success(LikeState(likedByMe = true, likeCount = 3)), result)
    }

    @Test
    fun `RP15 unlike wysyła DELETE i mapuje LikeOut`() = runTest {
        server.enqueue(Fixtures.json(200, """{"liked_by_me":false,"like_count":2}"""))

        val result = repo.unlike(Fixtures.REC_ID)

        val req = take()
        assertEquals("DELETE", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}/like", req.url.encodedPath)
        assertEquals(ApiResult.Success(LikeState(likedByMe = false, likeCount = 2)), result)
    }

    @Test
    fun `RP15 like porażka zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"Recording not found"}"""
        server.enqueue(Fixtures.json(404, body))
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), repo.like(Fixtures.REC_ID))
    }

    @Test
    fun `RP19 like i unlike z id nie-UUID dają 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.like("x"))
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.unlike("x"))
        assertEquals(0, server.requestCount)
    }
}
