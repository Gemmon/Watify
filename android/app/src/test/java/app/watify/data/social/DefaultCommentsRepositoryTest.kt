package app.watify.data.social

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

/** RP16–RP18 i RP19 (komentarze) w docs/mobile-spec.md (createApi bez tokenu). */
class DefaultCommentsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DefaultCommentsRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repo = DefaultCommentsRepository(createApi(server.url("/").toString(), OkHttpClient()).comments)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    private fun bodyJson(req: RecordedRequest): JsonObject =
        Json.parseToJsonElement(requireNotNull(req.body) { "brak treści" }.utf8()).jsonObject

    @Test
    fun `RP16 list wysyła limit i offset i mapuje komentarze`() = runTest {
        val items = listOf(
            Fixtures.commentOut(
                id = Fixtures.COMMENT_ID, authorId = Fixtures.USER_ID, authorName = "Jan K", content = "Hej",
                createdAt = "2026-11-21T09:00:00Z",
            ),
            Fixtures.commentOut(
                id = Fixtures.COMMENT_ID_2, authorId = Fixtures.OWNER_ID, authorName = "Ala", content = "Super",
                createdAt = "2026-11-21T10:00:00.123456+01:00",
            ),
        )
        server.enqueue(
            Fixtures.json(200, """{"items":[${items.joinToString(",")}],"total":25,"limit":20,"offset":0}"""),
        )

        val result = repo.list(Fixtures.REC_ID, 20, 0)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}/comments", req.url.encodedPath)
        assertEquals("20", req.url.queryParameter("limit"))
        assertEquals("0", req.url.queryParameter("offset"))
        assertEquals(
            ApiResult.Success(
                CommentPage(
                    items = listOf(
                        Comment(
                            id = Fixtures.COMMENT_ID, recordingId = Fixtures.REC_ID, authorId = Fixtures.USER_ID,
                            authorName = "Jan K", content = "Hej",
                            createdAtMillis = Instant.parse("2026-11-21T09:00:00Z").toEpochMilli(),
                        ),
                        Comment(
                            id = Fixtures.COMMENT_ID_2, recordingId = Fixtures.REC_ID, authorId = Fixtures.OWNER_ID,
                            authorName = "Ala", content = "Super",
                            createdAtMillis = Instant.parse("2026-11-21T09:00:00.123456Z").toEpochMilli(),
                        ),
                    ),
                    total = 25,
                    offset = 0,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP17 add wysyła content i mapuje 201`() = runTest {
        server.enqueue(Fixtures.json(201, Fixtures.commentOut(content = "Hej")))

        val result = repo.add(Fixtures.REC_ID, "Hej")

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/recordings/${Fixtures.REC_ID}/comments", req.url.encodedPath)
        val body = bodyJson(req)
        assertEquals(setOf("content"), body.keys)
        assertEquals(JsonPrimitive("Hej"), body["content"])
        assertEquals(
            ApiResult.Success(
                Comment(
                    id = Fixtures.COMMENT_ID, recordingId = Fixtures.REC_ID, authorId = Fixtures.USER_ID,
                    authorName = "Jan K", content = "Hej",
                    createdAtMillis = Instant.parse("2026-11-21T09:00:00Z").toEpochMilli(),
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP17 add wysyła treść bez zmian`() = runTest {
        server.enqueue(Fixtures.json(201, Fixtures.commentOut(content = "x")))
        val content = "  Zażółć gęślą jaźń 😀\nlinia  "

        repo.add(Fixtures.REC_ID, content)

        assertEquals(JsonPrimitive(content), bodyJson(take())["content"])
    }

    @Test
    fun `RP18 delete 204 to sukces`() = runTest {
        server.enqueue(Fixtures.empty(204))

        val result = repo.delete(Fixtures.COMMENT_ID)

        val req = take()
        assertEquals("DELETE", req.method)
        assertEquals("/comments/${Fixtures.COMMENT_ID}", req.url.encodedPath)
        assertEquals(ApiResult.Success(Unit), result)
    }

    @Test
    fun `RP18 delete 403 i 404 zwracają Failure z treścią`() = runTest {
        val forbidden = """{"detail":"You can only delete your own comments"}"""
        val notFound = """{"detail":"Comment not found"}"""
        server.enqueue(Fixtures.json(403, forbidden))
        server.enqueue(Fixtures.json(404, notFound))

        assertEquals(ApiResult.Failure(ApiFailure.Http(403, forbidden)), repo.delete(Fixtures.COMMENT_ID))
        assertEquals("/comments/${Fixtures.COMMENT_ID}", take().url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, notFound)), repo.delete(Fixtures.COMMENT_ID))
        assertEquals("DELETE", take().method)
    }

    @Test
    fun `RP19 list add delete z id nie-UUID dają 404 bez żądania`() = runTest {
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.list("x", 20, 0))
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.add("x", "a"))
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, null)), repo.delete("x"))
        assertEquals(0, server.requestCount)
    }
}
