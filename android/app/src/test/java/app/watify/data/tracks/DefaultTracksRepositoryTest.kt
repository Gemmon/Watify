package app.watify.data.tracks

import app.watify.core.ApiResult
import app.watify.core.network.JsonCorrectionsCall
import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.data.users.UserNames
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Track mapping and the parameters of lists, search and corrections: T1, T4, C5 and L1. */
class DefaultTracksRepositoryTest {
    private val server = TracksServer()
    private val api = server.network().api
    private val tracks = repository { ids -> ids.associateWith { "Artist" } }

    @After
    fun tearDown() = server.stop()

    private fun repository(names: UserNames) = DefaultTracksRepository(api, names, JsonCorrectionsCall(api.nullable))

    private fun answerTrack(json: String) {
        server.answer = { Fixtures.json(200, json) }
    }

    private suspend fun read(): Track = (tracks.get(Fixtures.TRACK_ID) as ApiResult.Success).value

    @Test
    fun `the fields of a track are mapped`() = net {
        answerTrack(
            Fixtures.track(
                title = "Night", visibility = "private", status = "ready",
                extra = """"media":{"cover_256_url":"http://s/256","cover_512_url":"http://s/512",""" +
                    """"expires_at":"${Fixtures.AT}","peaks_url":"http://s/peaks"}""",
            ),
        )
        val track = read()
        assertEquals(Fixtures.TRACK_ID, track.id)
        assertEquals("Night", track.title)
        assertEquals(Fixtures.OWNER_ID, track.ownerId)
        assertEquals("Artist", track.authorName)
        assertEquals(125.5, track.durationSeconds!!, 0.0001)
        assertEquals(Instant.parse(Fixtures.AT).toEpochMilli(), track.createdAtMillis)
        assertEquals(Instant.parse(Fixtures.AT).toEpochMilli(), track.publishedAtMillis)
        assertEquals(Visibility.Private, track.visibility)
        assertEquals(TrackStatus.Ready, track.status)
        assertEquals(AnalysisStatus.Done, track.analysisStatus)
        assertEquals("http://s/256", track.coverSmallUrl)
        assertEquals("http://s/512", track.coverLargeUrl)
        assertEquals("http://s/peaks", track.peaksUrl)
    }

    @Test
    fun `the like and play counts are mapped, and a track without a count shows zero`() = net {
        answerTrack(Fixtures.track(stats = """{"likes":12,"plays":3400,"updated_at":"${Fixtures.AT}"}"""))
        val counted = read()
        assertEquals(12, counted.likes)
        assertEquals(3400, counted.plays)
        answerTrack(Fixtures.track())
        assertEquals(0, read().likes)
        assertEquals(0, read().plays)
        assertEquals(0, Track(id = "t", title = "T").likes)
        assertEquals(0, Track(id = "t", title = "T").plays)
    }

    @Test
    fun `a correction is shown in place of the analysis and the key comes from the analysis`() = net {
        answerTrack(
            Fixtures.track(
                effective = """{"bpm":140.0,"genre":"Electronic","style":"Techno"}""",
                extra = """"analysis":{"bpm":70.0,"bpm_confidence":0.9,"key":"F","loudness_lufs":-9.0,"octave_flag":true,""" +
                    """"scale":"minor","top_genre":"Rock","top_style":"Indie"},""" +
                    """"overrides":{"bpm":140.0,"genre":"Electronic","style":"Techno"}""",
            ),
        )
        val track = read()
        assertEquals("Electronic", track.genre)
        assertEquals("Techno", track.style)
        assertEquals(140.0, track.bpm!!, 0.0)
        assertEquals("F minor", track.key)
        assertTrue(track.isCorrected)
    }

    @Test
    fun `a track without corrections or analysis has no values`() = net {
        answerTrack(
            Fixtures.track(
                effective = """{"bpm":null,"genre":null,"style":null}""",
                extra = """"analysis":null,"overrides":null""",
            ),
        )
        val track = read()
        assertNull(track.genre)
        assertNull(track.style)
        assertNull(track.bpm)
        assertNull(track.key)
        assertFalse(track.isCorrected)
    }

    @Test
    fun `a name that cannot be read stays empty and the list is shown`() = net {
        server.answer = { Fixtures.json(200, Fixtures.page(listOf(Fixtures.track()))) }
        val page = (repository { emptyMap() }.list(TrackSort.New) as ApiResult.Success).value
        assertEquals("", page.items.single().authorName)
        assertNull(page.next)
    }

    @Test
    fun `browsing sends the sort, the filters and the cursor`() = net {
        server.answer = {
            Fixtures.json(200, Fixtures.page(listOf(Fixtures.track(), Fixtures.track(id = Fixtures.TRACK_ID_2)), "next"))
        }
        val filters = TrackFilters(genre = "Electronic", style = "House", bpmMin = 120.0, bpmMax = 139.5)
        val page = (tracks.list(TrackSort.Popular, filters, limit = 30, cursor = "here") as ApiResult.Success).value
        assertEquals(listOf(Fixtures.TRACK_ID, Fixtures.TRACK_ID_2), page.items.map { it.id })
        assertEquals("next", page.next)

        val url = server.calls("GET", "/tracks").single().url
        assertEquals("popular", url.queryParameter("sort"))
        assertEquals("Electronic", url.queryParameter("genre"))
        assertEquals("House", url.queryParameter("style"))
        assertEquals(120.0, url.queryParameter("bpm_min")!!.toDouble(), 0.0)
        assertEquals(139.5, url.queryParameter("bpm_max")!!.toDouble(), 0.0)
        assertEquals("30", url.queryParameter("limit"))
        assertEquals("here", url.queryParameter("cursor"))
    }

    @Test
    fun `the own tracks come in every state`() = net {
        server.answer = {
            Fixtures.json(
                200,
                Fixtures.page(listOf(Fixtures.track(status = "draft"), Fixtures.track(id = Fixtures.TRACK_ID_2, status = "held_for_review")), "next"),
            )
        }
        val page = (tracks.mine(limit = 30, cursor = "here") as ApiResult.Success).value
        assertEquals(listOf(TrackStatus.Draft, TrackStatus.HeldForReview), page.items.map { it.status })
        assertEquals("next", page.next)

        val url = server.calls("GET", "/me/tracks").single().url
        assertNull(url.queryParameter("status"))
        assertEquals("30", url.queryParameter("limit"))
        assertEquals("here", url.queryParameter("cursor"))
    }

    @Test
    fun `search sends the words, the key and the sort and returns users too`() = net {
        server.answer = {
            Fixtures.json(
                200,
                """{"tracks":${Fixtures.page(listOf(Fixtures.track(title = "Found")), "next")},""" +
                    """"users":[{"display_name":"Ola","id":"${Fixtures.USER_ID}"}]}""",
            )
        }
        val filters = TrackFilters(genre = "Electronic", bpmMin = 100.0, key = "A minor")
        val found = (tracks.search("deep & dark", filters, SearchSort.Popular, limit = 10, cursor = "c") as ApiResult.Success).value
        assertEquals("Found", found.tracks.items.single().title)
        assertEquals("Artist", found.tracks.items.single().authorName)
        assertEquals("next", found.tracks.next)
        assertEquals(listOf(FoundUser(Fixtures.USER_ID, "Ola")), found.users)

        val url = server.calls("GET", "/search").single().url
        assertEquals("deep & dark", url.queryParameter("q"))
        assertEquals("Electronic", url.queryParameter("genre"))
        assertEquals(100.0, url.queryParameter("bpm_min")!!.toDouble(), 0.0)
        assertNull(url.queryParameter("bpm_max"))
        assertEquals("A minor", url.queryParameter("key"))
        assertEquals("popular", url.queryParameter("sort"))
        assertEquals("10", url.queryParameter("limit"))
        assertEquals("c", url.queryParameter("cursor"))
    }

    @Test
    fun `a correction sends null to clear and leaves out what did not change`() = net {
        answerTrack(Fixtures.track())
        tracks.correct(Fixtures.TRACK_ID, Corrections(genre = Change(null), bpm = Change(128.0)))
        val sent = server.calls("PUT", "/tracks/${Fixtures.TRACK_ID}/overrides").single().json()
        assertEquals(setOf("genre", "bpm"), sent.keys)
        assertEquals(JsonNull, sent["genre"])
        assertEquals(128.0, sent.str("bpm")!!.toDouble(), 0.0)
    }

    @Test
    fun `scaling the tempo sends only the action`() = net {
        answerTrack(Fixtures.track())
        tracks.scaleBpm(Fixtures.TRACK_ID, double = true)
        tracks.scaleBpm(Fixtures.TRACK_ID, double = false)
        val sent = server.calls("PUT", "/tracks/${Fixtures.TRACK_ID}/overrides").map { it.json() }
        assertEquals(listOf("double", "half"), sent.map { it.str("bpm_action") })
        assertTrue("$sent", sent.all { it.keys == setOf("bpm_action") })
    }
}

/** Answers by path and remembers every request. */
private class TracksServer : Dispatcher() {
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
