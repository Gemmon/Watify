package app.watify.data.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import app.watify.fakes.ContentFixtures
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

/** RP40–RP52 w docs/mobile-spec.md (repozytorium playlist; createApi bez tokenu). */
class DefaultPlaylistsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DefaultPlaylistsRepository

    private companion object {
        const val P = "88888888-8888-8888-8888-888888888888"
        const val U = Fixtures.USER_ID
        const val R = Fixtures.REC_ID
        const val I1 = "aaaaaaaa-0000-0000-0000-000000000001"
        const val I2 = "aaaaaaaa-0000-0000-0000-000000000002"
        const val I3 = "aaaaaaaa-0000-0000-0000-000000000003"
        const val CREATED = "2026-11-22T12:00:00Z"
        val CREATED_MS: Long = Instant.parse(CREATED).toEpochMilli()
        val REC_CREATED_MS: Long = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = createApi(server.url("/").toString(), OkHttpClient())
        repo = DefaultPlaylistsRepository(api.playlists, api.users)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    private fun bodyJson(req: RecordedRequest): JsonObject =
        Json.parseToJsonElement(requireNotNull(req.body) { "brak treści" }.utf8()).jsonObject

    private fun absentOrNull(body: JsonObject, key: String) =
        assertTrue("$key = ${body[key]}", !body.containsKey(key) || body[key] == JsonNull)

    // --- literały JSON (backend/openapi.json: PlaylistSummary, PlaylistOut, PlaylistItemOut, PlaylistPage) ---

    private fun str(v: String?) = if (v == null) "null" else "\"$v\""

    private fun summaryFields(
        id: String, name: String, description: String?, visibility: String,
        ownerId: String, ownerName: String, itemCount: Int, containsItemId: String?,
    ) = """"id":"$id","name":"$name","description":${str(description)},"visibility":"$visibility",""" +
        """"owner":{"id":"$ownerId","display_name":"$ownerName"},"created_at":"$CREATED",""" +
        """"item_count":$itemCount,"contains_item_id":${str(containsItemId)}"""

    private fun summaryJson(
        id: String = P, name: String = "Bieganie", description: String? = "opis", visibility: String = "public",
        ownerId: String = U, ownerName: String = "Jan K", itemCount: Int = 3, containsItemId: String? = null,
    ) = "{" + summaryFields(id, name, description, visibility, ownerId, ownerName, itemCount, containsItemId) + "}"

    private fun itemJson(id: String, recording: String?) =
        """{"id":"$id","added_at":"2026-11-23T08:00:00Z","recording":${recording ?: "null"}}"""

    private fun playlistJson(
        items: List<String>, id: String = P, name: String = "Bieganie", description: String? = null,
        visibility: String = "unlisted", ownerId: String = U, ownerName: String = "Jan K",
    ) = "{" + summaryFields(id, name, description, visibility, ownerId, ownerName, items.size, null) +
        ""","items":[${items.joinToString(",")}]}"""

    private fun pageJson(items: List<String>, total: Int, limit: Int, offset: Int) =
        """{"items":[${items.joinToString(",")}],"total":$total,"limit":$limit,"offset":$offset}"""

    /** `Recording` zmapowany z [ContentFixtures.recordingOut] (domyślne pola społeczności). */
    private fun rec(id: String, visibility: Visibility = Visibility.Public) = Recording(
        id = id, title = "Demo", authorName = "Ala", durationSeconds = 125.5, sizeBytes = 3,
        createdAtMillis = REC_CREATED_MS, ownerId = ContentFixtures.OWNER_ID_2, visibility = visibility,
    )

    private fun summary(
        id: String = P, name: String = "Bieganie", description: String? = "opis",
        visibility: Visibility = Visibility.Public, ownerId: String = U, ownerName: String = "Jan K",
        itemCount: Int = 3, containsItemId: String? = null,
    ) = PlaylistSummary(
        id = id, name = name, description = description, visibility = visibility, ownerId = ownerId,
        ownerName = ownerName, createdAtMillis = CREATED_MS, itemCount = itemCount, containsItemId = containsItemId,
    )

    // --- RP40 / RP41 listForUser ---

    @Test
    fun `RP40 listForUser wysyła limit i offset bez contains i mapuje stronę`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                pageJson(
                    listOf(
                        summaryJson(id = P, name = "Bieganie", description = "opis", visibility = "public", itemCount = 3),
                        summaryJson(
                            id = I1, name = "Nocne", description = null, visibility = "unlisted",
                            ownerName = "Jan K", itemCount = 0, containsItemId = null,
                        ),
                    ),
                    total = 42, limit = 20, offset = 40,
                ),
            ),
        )

        val result = repo.listForUser(U, 20, 40)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/users/$U/playlists", req.url.encodedPath)
        assertEquals("20", req.url.queryParameter("limit"))
        assertEquals("40", req.url.queryParameter("offset"))
        assertTrue("contains nie powinno być wysłane: ${req.url}", "contains" !in req.url.queryParameterNames)
        assertEquals(
            ApiResult.Success(
                PlaylistPage(
                    items = listOf(
                        summary(id = P, name = "Bieganie", description = "opis", visibility = Visibility.Public, itemCount = 3),
                        summary(id = I1, name = "Nocne", description = null, visibility = Visibility.Unlisted, itemCount = 0),
                    ),
                    total = 42,
                    offset = 40,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP40 listForUser mapuje owner i created_at ze strefą`() = runTest {
        val body = """{"items":[{"id":"$P","name":"A","description":null,"visibility":"public",""" +
            """"owner":{"id":"${ContentFixtures.OWNER_ID_2}","display_name":"Ala"},""" +
            """"created_at":"2026-11-22T14:00:00.250+02:00","item_count":7,"contains_item_id":null}],""" +
            """"total":1,"limit":20,"offset":0}"""
        server.enqueue(Fixtures.json(200, body))

        val page = (repo.listForUser(U, 20, 0) as ApiResult.Success).value

        val item = page.items.single()
        assertEquals(ContentFixtures.OWNER_ID_2, item.ownerId)
        assertEquals("Ala", item.ownerName)
        assertEquals(Instant.parse("2026-11-22T12:00:00.250Z").toEpochMilli(), item.createdAtMillis)
        assertEquals(7, item.itemCount)
        assertNull(item.description)
        assertNull(item.containsItemId)
        assertEquals(1, page.total)
        assertEquals(0, page.offset)
    }

    @Test
    fun `RP41 listForUser z contains wysyła parametr i mapuje contains_item_id`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                pageJson(
                    listOf(
                        summaryJson(id = P, containsItemId = I2),
                        summaryJson(id = I3, containsItemId = null),
                    ),
                    total = 2, limit = 100, offset = 0,
                ),
            ),
        )

        val result = repo.listForUser(U, 100, 0, contains = R)

        val req = take()
        assertEquals("/users/$U/playlists", req.url.encodedPath)
        assertEquals("100", req.url.queryParameter("limit"))
        assertEquals("0", req.url.queryParameter("offset"))
        assertEquals(R, req.url.queryParameter("contains"))
        val items = (result as ApiResult.Success).value.items
        assertEquals(listOf(I2, null), items.map { it.containsItemId })
    }

    // --- RP42 get ---

    @Test
    fun `RP42 get mapuje playlistę i wpisy w kolejności odpowiedzi, także usunięte`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                playlistJson(
                    items = listOf(
                        itemJson(I3, ContentFixtures.recordingOut(id = Fixtures.REC_ID_2, visibility = "unlisted")),
                        itemJson(I1, null),
                        itemJson(I2, ContentFixtures.recordingOut(id = R, visibility = "public")),
                    ),
                    description = null, visibility = "unlisted",
                ),
            ),
        )

        val result = repo.get(P)

        val req = take()
        assertEquals("GET", req.method)
        assertEquals("/playlists/$P", req.url.encodedPath)
        assertEquals(
            ApiResult.Success(
                Playlist(
                    id = P, name = "Bieganie", description = null, visibility = Visibility.Unlisted,
                    ownerId = U, ownerName = "Jan K", createdAtMillis = CREATED_MS, itemCount = 3,
                    items = listOf(
                        PlaylistEntry(I3, rec(Fixtures.REC_ID_2, Visibility.Unlisted)),
                        PlaylistEntry(I1, null),
                        PlaylistEntry(I2, rec(R, Visibility.Public)),
                    ),
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP42 get mapuje pola społeczności nagrania we wpisie jak RP10`() = runTest {
        val recording = Fixtures.recordingOut(
            id = R, ratingAverage = "4.25", ratingCount = 4, likeCount = 2, commentCount = 7,
            myRating = "3.5", likedByMe = "true",
        )
        server.enqueue(Fixtures.json(200, playlistJson(items = listOf(itemJson(I1, recording)), description = "opis")))

        val playlist = (repo.get(P) as ApiResult.Success).value

        assertEquals("opis", playlist.description)
        val r = requireNotNull(playlist.items.single().recording)
        assertEquals(4.25, requireNotNull(r.ratingAverage), 0.0)
        assertEquals(4, r.ratingCount)
        assertEquals(2, r.likeCount)
        assertEquals(7, r.commentCount)
        assertEquals(3.5, requireNotNull(r.myRating), 0.0)
        assertEquals(true, r.likedByMe)
        assertEquals(Fixtures.OWNER_ID, r.ownerId)
        assertEquals("Ala", r.authorName)
    }

    // --- RP43 create ---

    @Test
    fun `RP43 create bez opisu publiczna`() = runTest {
        server.enqueue(Fixtures.json(201, summaryJson(name = "Bieganie", description = null, visibility = "public", itemCount = 0)))

        val result = repo.create("Bieganie", null, Visibility.Public)

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/playlists", req.url.encodedPath)
        val body = bodyJson(req)
        assertEquals(JsonPrimitive("Bieganie"), body["name"])
        assertEquals(JsonPrimitive("public"), body["visibility"])
        absentOrNull(body, "description")
        assertEquals(
            ApiResult.Success(summary(name = "Bieganie", description = null, visibility = Visibility.Public, itemCount = 0)),
            result,
        )
    }

    @Test
    fun `RP43 create z opisem niepubliczna`() = runTest {
        server.enqueue(Fixtures.json(201, summaryJson(name = "W", description = "opis", visibility = "unlisted", itemCount = 0)))

        val result = repo.create("W", "opis", Visibility.Unlisted)

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/playlists", req.url.encodedPath)
        val body = bodyJson(req)
        assertEquals(JsonPrimitive("W"), body["name"])
        assertEquals(JsonPrimitive("opis"), body["description"])
        assertEquals(JsonPrimitive("unlisted"), body["visibility"])
        assertEquals(
            ApiResult.Success(summary(name = "W", description = "opis", visibility = Visibility.Unlisted, itemCount = 0)),
            result,
        )
    }

    // --- RP44 update ---

    @Test
    fun `RP44 update samej nazwy`() = runTest {
        server.enqueue(Fixtures.json(200, summaryJson(name = "Nowa")))

        val result = repo.update(P, "Nowa", null, null)

        val req = take()
        assertEquals("PATCH", req.method)
        assertEquals("/playlists/$P", req.url.encodedPath)
        val body = bodyJson(req)
        assertEquals(JsonPrimitive("Nowa"), body["name"])
        absentOrNull(body, "description")
        absentOrNull(body, "visibility")
        assertEquals(ApiResult.Success(summary(name = "Nowa")), result)
    }

    @Test
    fun `RP44 update z pustym opisem wysyła pusty napis`() = runTest {
        server.enqueue(Fixtures.json(200, summaryJson(description = null, visibility = "unlisted")))

        val result = repo.update(P, null, "", Visibility.Unlisted)

        val req = take()
        assertEquals("PATCH", req.method)
        assertEquals("/playlists/$P", req.url.encodedPath)
        val body = bodyJson(req)
        assertEquals("pusty opis to \"\", nie null", JsonPrimitive(""), body["description"])
        assertEquals(JsonPrimitive("unlisted"), body["visibility"])
        absentOrNull(body, "name")
        assertEquals(ApiResult.Success(summary(description = null, visibility = Visibility.Unlisted)), result)
    }

    // --- RP45 delete ---

    @Test
    fun `RP45 delete 204 daje Success`() = runTest {
        server.enqueue(Fixtures.empty(204))

        val result = repo.delete(P)

        val req = take()
        assertEquals("DELETE", req.method)
        assertEquals("/playlists/$P", req.url.encodedPath)
        assertEquals(ApiResult.Success(Unit), result)
    }

    @Test
    fun `RP45 delete 403 daje Failure z treścią`() = runTest {
        val body = """{"detail":"You can only delete your own playlists"}"""
        server.enqueue(Fixtures.json(403, body))

        val result = repo.delete(P)

        assertEquals("/playlists/$P", take().url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(403, body)), result)
    }

    @Test
    fun `RP45 delete 404 daje Failure z treścią`() = runTest {
        val body = """{"detail":"Playlist not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.delete(P)

        assertEquals("DELETE", take().method)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }

    // --- RP46 / RP47 addItem ---

    @Test
    fun `RP46 addItem wysyła recording_id i mapuje wpis`() = runTest {
        server.enqueue(Fixtures.json(201, itemJson(I1, ContentFixtures.recordingOut(id = R, visibility = "unlisted"))))

        val result = repo.addItem(P, R)

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/playlists/$P/items", req.url.encodedPath)
        assertEquals(JsonPrimitive(R), bodyJson(req)["recording_id"])
        assertEquals(ApiResult.Success(PlaylistEntry(I1, rec(R, Visibility.Unlisted))), result)
    }

    @Test
    fun `RP47 addItem 409 daje Failure z treścią`() = runTest {
        val body = """{"detail":"Recording already in playlist"}"""
        server.enqueue(Fixtures.json(409, body))

        assertEquals(ApiResult.Failure(ApiFailure.Http(409, body)), repo.addItem(P, R))
        assertEquals("/playlists/$P/items", take().url.encodedPath)
    }

    @Test
    fun `RP47 addItem 404 daje Failure z treścią`() = runTest {
        val body = """{"detail":"Recording not found"}"""
        server.enqueue(Fixtures.json(404, body))

        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), repo.addItem(P, R))
        assertEquals("/playlists/$P/items", take().url.encodedPath)
    }

    // --- RP48 removeItem ---

    @Test
    fun `RP48 removeItem 204 daje Success`() = runTest {
        server.enqueue(Fixtures.empty(204))

        val result = repo.removeItem(P, I1)

        val req = take()
        assertEquals("DELETE", req.method)
        assertEquals("/playlists/$P/items/$I1", req.url.encodedPath)
        assertEquals(ApiResult.Success(Unit), result)
    }

    @Test
    fun `RP48 removeItem 404 daje Failure z treścią`() = runTest {
        val body = """{"detail":"Playlist item not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.removeItem(P, I1)

        assertEquals("/playlists/$P/items/$I1", take().url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }

    // --- RP49 / RP50 reorder ---

    @Test
    fun `RP49 reorder wysyła item_ids w podanej kolejności i mapuje playlistę`() = runTest {
        server.enqueue(
            Fixtures.json(
                200,
                playlistJson(
                    items = listOf(
                        itemJson(I3, ContentFixtures.recordingOut(id = Fixtures.REC_ID_2)),
                        itemJson(I1, ContentFixtures.recordingOut(id = R)),
                        itemJson(I2, null),
                    ),
                ),
            ),
        )

        val result = repo.reorder(P, listOf(I3, I1, I2))

        val req = take()
        assertEquals("PUT", req.method)
        assertEquals("/playlists/$P/order", req.url.encodedPath)
        assertEquals(
            JsonArray(listOf(JsonPrimitive(I3), JsonPrimitive(I1), JsonPrimitive(I2))),
            bodyJson(req)["item_ids"],
        )
        assertEquals(
            ApiResult.Success(
                Playlist(
                    id = P, name = "Bieganie", description = null, visibility = Visibility.Unlisted,
                    ownerId = U, ownerName = "Jan K", createdAtMillis = CREATED_MS, itemCount = 3,
                    items = listOf(
                        PlaylistEntry(I3, rec(Fixtures.REC_ID_2)),
                        PlaylistEntry(I1, rec(R)),
                        PlaylistEntry(I2, null),
                    ),
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP49 reorder pustej listy wysyła pustą tablicę`() = runTest {
        server.enqueue(Fixtures.json(200, playlistJson(items = emptyList())))

        val result = repo.reorder(P, emptyList())

        val req = take()
        assertEquals("PUT", req.method)
        assertEquals("/playlists/$P/order", req.url.encodedPath)
        assertEquals(JsonArray(emptyList()), bodyJson(req)["item_ids"])
        val playlist = (result as ApiResult.Success).value
        assertEquals(emptyList<PlaylistEntry>(), playlist.items)
        assertEquals(0, playlist.itemCount)
    }

    @Test
    fun `RP50 reorder 409 daje Failure z treścią`() = runTest {
        val body = """{"detail":"Order must list every playlist item exactly once"}"""
        server.enqueue(Fixtures.json(409, body))

        assertEquals(ApiResult.Failure(ApiFailure.Http(409, body)), repo.reorder(P, listOf(I1, I2)))
        assertEquals("/playlists/$P/order", take().url.encodedPath)
    }

    // --- RP51 id nie-UUID ---

    @Test
    fun `RP51 identyfikatory nie-UUID dają 404 bez żądania`() = runTest {
        val notFound = ApiResult.Failure(ApiFailure.Http(404, null))
        assertEquals("listForUser(x)", notFound, repo.listForUser("x", 20, 0))
        assertEquals("listForUser(contains=x)", notFound, repo.listForUser(U, 20, 0, "x"))
        assertEquals("get(x)", notFound, repo.get("x"))
        assertEquals("update(x)", notFound, repo.update("x", "a", null, null))
        assertEquals("delete(x)", notFound, repo.delete("x"))
        assertEquals("addItem(x, r)", notFound, repo.addItem("x", R))
        assertEquals("addItem(p, x)", notFound, repo.addItem(P, "x"))
        assertEquals("removeItem(x, i)", notFound, repo.removeItem("x", I1))
        assertEquals("removeItem(p, x)", notFound, repo.removeItem(P, "x"))
        assertEquals("reorder(x, [])", notFound, repo.reorder("x", emptyList()))
        assertEquals("reorder(p, [i1, x])", notFound, repo.reorder(P, listOf(I1, "x")))
        assertEquals(0, server.requestCount)
    }

    // --- RP52 404 ---

    @Test
    fun `RP52 get 404 daje Failure z treścią`() = runTest {
        val body = """{"detail":"Playlist not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.get(P)

        assertEquals("/playlists/$P", take().url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }

    @Test
    fun `RP52 listForUser 404 daje Failure z treścią`() = runTest {
        val body = """{"detail":"User not found"}"""
        server.enqueue(Fixtures.json(404, body))

        val result = repo.listForUser(U, 20, 0)

        assertEquals("/users/$U/playlists", take().url.encodedPath)
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, body)), result)
    }
}
