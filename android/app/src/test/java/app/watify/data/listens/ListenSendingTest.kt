package app.watify.data.listens

import app.watify.core.network.Network
import app.watify.core.session.SessionStore
import app.watify.fakes.FakeSessionStore
import app.watify.fakes.Fixtures
import app.watify.player.ListenEnd
import app.watify.player.queue.ListenSource
import app.watify.player.queue.QueueTrack
import app.watify.ui.testing.FakeClock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sending listen events: E4 to E7. */
class ListenSendingTest {
    private val server = ListensServer()
    private val store = MemoryListenStore()
    private val sender = ListenSender(server.network().api.engagement, store)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock = FakeClock(Instant.parse(Fixtures.AT).toEpochMilli())
    private val sendLaterCalls = AtomicInteger()
    private val user: String? = "jan"
    private val recorder = ListenRecorder(store, sender, { user }, clock, scope) { sendLaterCalls.incrementAndGet() }

    @After
    fun tearDown() {
        scope.cancel()
        server.stop()
    }

    private fun accepted() = Fixtures.json(200, """{"accepted":1,"duplicates":0,"ignored":0}""")

    private fun event(n: Int, user: String = "jan", end: StoredListen.End? = null) = StoredListen(
        uuid(n), user, Fixtures.TRACK_ID, "search", 1_000L + n, Instant.parse(Fixtures.AT).toEpochMilli(), end,
    )

    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    private fun RecordedRequest.events(): List<JsonObject> = json().getValue("events").jsonArray.map { it.jsonObject }

    private fun batches() = server.calls("POST", "/listens").map { it.events() }

    @Test
    fun `a start and an end have the fields of the API`() = net {
        server.answer = { accepted() }
        store.add(event(1))
        store.add(event(2, end = StoredListen.End(31_000, ListenEnd.Skip)))
        assertTrue(sender.flush("jan"))
        val (start, end) = batches().single()
        assertEquals(uuid(1), start.str("client_event_id"))
        assertEquals("start", start.str("event"))
        assertEquals(Fixtures.TRACK_ID, start.str("track_id"))
        assertEquals("search", start.str("source"))
        assertEquals("1001", start.str("position_ms"))
        assertEquals(Instant.parse(Fixtures.AT), OffsetDateTime.parse(start.str("occurred_at")).toInstant())
        assertNull(start.str("listened_ms"))
        assertNull(start.str("reason"))
        assertEquals("end", end.str("event"))
        assertEquals("31000", end.str("listened_ms"))
        assertEquals("skip", end.str("reason"))
        assertEquals(emptyList<StoredListen>(), store.of("jan"))
    }

    @Test
    fun `batches hold at most 100 events and together all of them`() = net {
        server.answer = { accepted() }
        repeat(250) { store.add(event(it)) }
        assertTrue(sender.flush("jan"))
        assertTrue(batches().all { it.size in 1..100 })
        assertEquals((0 until 250).map(::uuid), batches().flatten().map { it.str("client_event_id") })
        assertEquals(emptyList<StoredListen>(), store.of("jan"))
    }

    @Test
    fun `a refused batch is removed`() = net {
        for (status in listOf(400, 403, 404, 422)) {
            server.answer = { Fixtures.empty(status) }
            store.add(event(status))
            assertTrue("$status", sender.flush("jan"))
            assertEquals("$status", emptyList<StoredListen>(), store.of("jan"))
        }
    }

    @Test
    fun `a batch that may work later is kept`() = net {
        store.add(event(1))
        for (status in listOf(401, 408, 429, 500, 503)) {
            server.answer = { Fixtures.empty(status) }
            assertFalse("$status", sender.flush("jan"))
            assertEquals("$status", listOf(uuid(1)), store.of("jan").map { it.id })
        }
    }

    @Test
    fun `an event sent again keeps its id`() = net {
        store.add(event(1))
        server.answer = { Fixtures.empty(503) }
        sender.flush("jan")
        server.answer = { accepted() }
        sender.flush("jan")
        assertEquals(setOf(uuid(1)), batches().flatten().map { it.str("client_event_id") }.toSet())
        assertTrue(batches().size >= 2)
    }

    @Test
    fun `recorded events are sent with an id of their own and the source of the queue`() = net {
        server.answer = { accepted() }
        recorder.start("jan", TRACK, 0)
        eventually { batches().flatten().size == 1 }
        recorder.end("jan", TRACK, 40_000, 35_000, ListenEnd.Complete)
        eventually { batches().flatten().size == 2 && store.size() == 0 }
        val (start, end) = batches().flatten()
        assertNotEquals(start.str("client_event_id"), end.str("client_event_id"))
        assertEquals("start", start.str("event"))
        assertEquals("recs:more_like_this", start.str("source"))
        assertEquals(clock.now, OffsetDateTime.parse(start.str("occurred_at")).toInstant().toEpochMilli())
        assertEquals("complete", end.str("reason"))
        assertEquals("35000", end.str("listened_ms"))
        assertEquals("40000", end.str("position_ms"))
    }

    @Test
    fun `an event stored just after the last look at the store is sent too`() = net {
        server.answer = { accepted() }
        // The sender has read an empty store, and the event comes before its job is over.
        val second = CompletableDeferred<Unit>()
        store.onEmptyRead = {
            store.onEmptyRead = null
            recorder.end("jan", TRACK, 40_000, 35_000, ListenEnd.Complete)
            eventually { store.size() == 1 }
            delay(200) // Lets the recorder ask for a send while this one still runs.
            second.complete(Unit)
        }
        recorder.start("jan", TRACK, 0)
        second.await()
        eventually { batches().flatten().size == 2 && store.size() == 0 }
        assertEquals(listOf("start", "end"), batches().flatten().map { it.str("event") })
    }

    @Test
    fun `an event is stored before it is sent`() = net {
        val storedAtSend = CopyOnWriteArrayList<Int>()
        server.answer = { storedAtSend += store.size(); accepted() }
        recorder.start("jan", TRACK, 0)
        eventually { storedAtSend.isNotEmpty() }
        assertEquals(1, storedAtSend.first())
    }

    @Test
    fun `an event that could not be sent stays and is left for later`() = net {
        server.answer = { Fixtures.empty(503) }
        recorder.start("jan", TRACK, 0)
        eventually { sendLaterCalls.get() > 0 }
        assertEquals(1, store.size())
    }

    @Test
    fun `finish sends what is waiting`() = net {
        server.answer = { accepted() }
        recorder.end("jan", TRACK, 5_000, 5_000, ListenEnd.Stop)
        recorder.finish()
        assertEquals(listOf("stop"), batches().flatten().distinctBy { it.str("client_event_id") }.map { it.str("reason") })
        assertEquals(0, store.size())
    }

    @Test
    fun `finish drops what could not be sent`() = net {
        server.answer = { Fixtures.empty(503) }
        store.add(event(1))
        recorder.finish()
        assertEquals(0, store.size())
    }

    private class MemoryListenStore : ListenStore {
        private val events = CopyOnWriteArrayList<StoredListen>()

        /** Runs after a read that found nothing, before the reader gets the answer. */
        @Volatile
        var onEmptyRead: (suspend () -> Unit)? = null
        fun size() = events.size
        override suspend fun add(event: StoredListen) { events += event }
        override suspend fun of(userId: String): List<StoredListen> {
            val found = events.filter { it.userId == userId }
            if (found.isEmpty()) onEmptyRead?.invoke()
            return found
        }
        override suspend fun remove(ids: Set<String>) { events.removeAll { it.id in ids } }
        override suspend fun clear() = events.clear()
    }

    private companion object {
        val TRACK = QueueTrack(
            uid = "q1", id = Fixtures.TRACK_ID, title = "Demo", ownerId = Fixtures.OWNER_ID, ownerName = "Artist",
            listenSource = ListenSource.SIMILAR,
        )
    }
}

/** Answers by path and remembers every request. */
private class ListensServer : Dispatcher() {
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

private suspend fun eventually(check: () -> Boolean) {
    while (!check()) delay(10)
}
