package app.watify.data.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.data.playlists.PlaylistVisibility
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playlists and their entries: Y1, Y4 and Y5. */
class DefaultPlaylistsRepositoryTest {
    private val server = PlaylistsServer()
    private val playlists =
        DefaultPlaylistsRepository(server.network().api.playlists) { ids -> ids.associateWith { "Artist" } }

    @After
    fun tearDown() = server.stop()

    private fun playlist(title: String = "Mix", visibility: String = "public", removed: Boolean = false) =
        """{"created_at":"${Fixtures.AT}","id":"${Fixtures.PLAYLIST_ID}","owner_id":"${Fixtures.OWNER_ID}",""" +
            """"removed":$removed,"title":"$title","track_count":9,"updated_at":"${Fixtures.AT}","visibility":"$visibility"}"""

    private fun entry(position: Int, trackId: String = Fixtures.TRACK_ID) =
        """{"added_at":"${Fixtures.AT}","position":$position,"track":${Fixtures.track(id = trackId)}}"""

    @Test
    fun `a playlist is mapped`() = net {
        server.answer = { Fixtures.json(200, playlist(visibility = "private", removed = true)) }
        val at = Instant.parse(Fixtures.AT).toEpochMilli()
        assertEquals(
            ApiResult.Success(
                Playlist(Fixtures.PLAYLIST_ID, "Mix", PlaylistVisibility.Private, Fixtures.OWNER_ID, 9, isRemoved = true, at, at),
            ),
            playlists.get(Fixtures.PLAYLIST_ID),
        )
    }

    @Test
    fun `the first tracks of the cover are mapped in order, also one without a picture`() = net {
        val covers = """[{"track_id":"${Fixtures.TRACK_ID}","cover_256_url":"https://s/256","cover_512_url":"https://s/512",""" +
            """"cover_version":"v1"},{"track_id":"${Fixtures.OWNER_ID}","cover_256_url":null,"cover_512_url":null,"cover_version":null}]"""
        server.answer = { Fixtures.json(200, playlist().dropLast(1) + ",\"covers\":$covers}") }
        assertEquals(
            listOf(
                PlaylistCoverTrack(Fixtures.TRACK_ID, "https://s/256", "https://s/512", "v1"),
                PlaylistCoverTrack(Fixtures.OWNER_ID),
            ),
            (playlists.get(Fixtures.PLAYLIST_ID) as ApiResult.Success).value.covers,
        )
    }

    @Test
    fun `an unlisted playlist keeps its level both ways`() = net {
        server.answer = { Fixtures.json(200, playlist(visibility = "unlisted")) }
        assertEquals(PlaylistVisibility.Unlisted, (playlists.get(Fixtures.PLAYLIST_ID) as ApiResult.Success).value.visibility)
        playlists.update(Fixtures.PLAYLIST_ID, visibility = PlaylistVisibility.Unlisted)
        assertEquals("unlisted", server.calls("PATCH", "/playlists/${Fixtures.PLAYLIST_ID}").single().json().str("visibility"))
    }

    @Test
    fun `changes tells about every playlist made, changed or deleted, but not about a failure`() = net {
        val seen = Channel<Unit>(Channel.UNLIMITED)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { playlists.changes.collect { seen.send(it) } }
        server.answer = { request ->
            if (request.method == "DELETE") MockResponse(code = 204) else Fixtures.json(200, playlist())
        }
        playlists.create("Mix", PlaylistVisibility.Public)
        seen.receive()
        playlists.update(Fixtures.PLAYLIST_ID, title = "New")
        seen.receive()
        playlists.delete(Fixtures.PLAYLIST_ID)
        seen.receive()
        server.answer = { MockResponse(code = 500) }
        assertTrue(playlists.delete(Fixtures.PLAYLIST_ID) is ApiResult.Failure)
        yield()
        assertTrue(seen.isEmpty)
        job.cancel()
    }

    @Test
    fun `entries of all pages keep the positions of the API`() = net {
        server.answer = { request ->
            when (request.url.queryParameter("cursor")) {
                null -> Fixtures.json(200, Fixtures.page(listOf(entry(0), entry(3, Fixtures.TRACK_ID_2)), "c2"))
                "c2" -> Fixtures.json(200, Fixtures.page(listOf(entry(4)), "c3"))
                else -> Fixtures.json(200, Fixtures.page(listOf(entry(9, Fixtures.TRACK_ID_2))))
            }
        }
        val entries = (playlists.entries(Fixtures.PLAYLIST_ID) as ApiResult.Success).value
        assertEquals(listOf(0, 3, 4, 9), entries.map { it.position })
        assertEquals(
            "the same track may be there twice",
            listOf(Fixtures.TRACK_ID, Fixtures.TRACK_ID_2, Fixtures.TRACK_ID, Fixtures.TRACK_ID_2),
            entries.map { it.track.id },
        )
        assertTrue(entries.all { it.track.authorName == "Artist" })
        val calls = server.calls("GET", "/playlists/${Fixtures.PLAYLIST_ID}/tracks")
        assertEquals(listOf(null, "c2", "c3"), calls.map { it.url.queryParameter("cursor") })
        assertTrue(calls.all { (it.url.queryParameter("limit")?.toInt() ?: 20) in 1..100 })
    }

    @Test
    fun `a failed page fails the whole list of entries`() = net {
        server.answer = {
            if (it.url.queryParameter("cursor") == null) Fixtures.json(200, Fixtures.page(listOf(entry(0)), "c2"))
            else Fixtures.empty(503)
        }
        assertEquals(ApiResult.Failure(ApiFailure.Http(503, null)), playlists.entries(Fixtures.PLAYLIST_ID))
    }

    @Test
    fun `removing uses the position`() = net {
        server.answer = { Fixtures.empty(204) }
        assertEquals(ApiResult.Success(Unit), playlists.removeAt(Fixtures.PLAYLIST_ID, 7))
        assertEquals("DELETE /playlists/${Fixtures.PLAYLIST_ID}/tracks/7", server.seen.single().route)
    }

    @Test
    fun `moving sends both positions`() = net {
        server.answer = { Fixtures.empty(204) }
        assertEquals(ApiResult.Success(Unit), playlists.move(Fixtures.PLAYLIST_ID, from = 7, to = 4))
        val sent = server.calls("POST", "/playlists/${Fixtures.PLAYLIST_ID}/reorder").single().json()
        assertEquals("7", sent.str("from"))
        assertEquals("4", sent.str("to"))
    }

    @Test
    fun `adding a track answers its position`() = net {
        server.answer = { Fixtures.json(201, """{"position":12}""") }
        assertEquals(ApiResult.Success(12), playlists.addTrack(Fixtures.PLAYLIST_ID, Fixtures.TRACK_ID))
        val sent = server.calls("POST", "/playlists/${Fixtures.PLAYLIST_ID}/tracks").single().json()
        assertEquals(Fixtures.TRACK_ID, sent.str("track_id"))
    }

    @Test
    fun `an update has no value for a field that stays`() = net {
        server.answer = { Fixtures.json(200, playlist("New")) }
        playlists.update(Fixtures.PLAYLIST_ID, title = "New")
        playlists.update(Fixtures.PLAYLIST_ID, visibility = PlaylistVisibility.Private)
        val (first, second) = server.calls("PATCH", "/playlists/${Fixtures.PLAYLIST_ID}").map { it.json() }
        assertEquals("New", first.str("title"))
        assertNull(first.str("visibility"))
        assertNull(second.str("title"))
        assertEquals("private", second.str("visibility"))
    }
}

/** Answers by path and remembers every request. */
private class PlaylistsServer : Dispatcher() {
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

/** Real time, as the code under test may have timeouts of its own around real connections. */
private fun net(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }
