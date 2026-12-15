package app.watify.core.network

import app.watify.core.ApiFailure
import app.watify.api.models.AddTrack
import app.watify.api.models.PlaylistCreate
import app.watify.core.ApiResult
import app.watify.core.error.problemType
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ApiCallTest {
    private lateinit var server: MockWebServer
    private lateinit var api: WatifyApi

    private fun apiOf(server: MockWebServer) = Network(server.url("/").toString(), FakeSessionStore()).api

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = apiOf(server)
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun `a 2xx answer becomes the object`() = runTest {
        server.enqueue(Fixtures.json(200, Fixtures.page(listOf(Fixtures.track(title = "First")), "next")))
        val page = (apiCall { api.browse.listTracks() } as ApiResult.Success).value
        assertEquals("next", page.nextCursor)
        assertEquals("First", page.items.single().title)
        assertEquals(Fixtures.TRACK_ID, page.items.single().id.toString())
    }

    @Test
    fun `an error status keeps the raw body`() = runTest {
        server.enqueue(Fixtures.json(404, """{"detail":"gone"}"""))
        server.enqueue(Fixtures.empty(503))
        assertEquals(ApiResult.Failure(ApiFailure.Http(404, """{"detail":"gone"}""")), apiCall { api.browse.listTracks() })
        assertEquals(ApiResult.Failure(ApiFailure.Http(503, null)), apiCall { api.browse.listTracks() })
    }

    @Test
    fun `no server is a network failure`() = runTest {
        val dead = MockWebServer().also { it.start() }
        val deadApi = apiOf(dead)
        dead.close()
        assertEquals(ApiResult.Failure(ApiFailure.Network), apiCall { deadApi.browse.listTracks() })
    }

    @Test
    fun `a broken connection is a network failure`() = runTest {
        // A few copies, as OkHttp may send the request again.
        repeat(3) { server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build()) }
        assertEquals(ApiResult.Failure(ApiFailure.Network), apiCall { api.browse.listTracks() })
    }

    @Test
    fun `broken JSON is an unexpected failure`() = runTest {
        server.enqueue(Fixtures.json(200, """{"items": [ no json"""))
        val failure = (apiCall { api.browse.listTracks() } as ApiResult.Failure).failure
        assertTrue("$failure", failure is ApiFailure.Unexpected)
    }

    @Test
    fun `204 becomes Unit`() = runTest {
        server.enqueue(Fixtures.empty(204))
        assertEquals(ApiResult.Success(Unit), apiCall { api.tracks.deleteTrackOverrides(java.util.UUID.fromString(Fixtures.TRACK_ID)) })
    }

    @Test
    fun `terms that were not accepted are reported, except where the screen goes on by itself`() = runTest {
        val network = Network(server.url("/").toString(), FakeSessionStore())
        var reported = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { network.termsRequired.collect { reported++ } }
        repeat(2) { server.enqueue(Fixtures.problem(403, "terms-not-accepted")) }
        server.enqueue(Fixtures.problem(403, "upload-banned"))
        val id = java.util.UUID.fromString(Fixtures.PLAYLIST_ID)
        apiCall { network.api.playlists.createPlaylist(PlaylistCreate(title = "Mix")) }
        assertEquals(0, reported)
        val track = AddTrack(java.util.UUID.fromString(Fixtures.TRACK_ID))
        val refused = apiCall { network.api.playlists.addPlaylistTrack(id, track) }
        assertEquals("terms-not-accepted", (refused as ApiResult.Failure).failure.problemType())
        apiCall { network.api.playlists.deletePlaylist(id) }
        assertEquals(1, reported)
    }
}
