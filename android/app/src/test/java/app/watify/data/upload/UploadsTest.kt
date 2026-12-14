package app.watify.data.upload

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.watify.data.tracks.Visibility
import app.watify.fakes.Fixtures
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Uploads remembered on the device: U10. */
class UploadsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "uploads.preferences_pb") }
    }
    private val store by lazy { DataStoreUploadJobStore(dataStore) }
    private val queue = RecordingQueue()
    private val user = MutableStateFlow<String?>("jan")
    private val progress = MutableStateFlow<Pair<String, Int>?>(null)
    private val ids = AtomicInteger()
    private val uploads by lazy {
        DefaultUploadsRepository(store, queue, user, progress) { "job${ids.incrementAndGet()}" }
    }

    @After
    fun tearDown() = scope.cancel()

    private fun job(id: String, stage: UploadStage = UploadStage.Waiting, userId: String = "jan", trackId: String? = null) =
        UploadJob(id, FORM, userId, stage, trackId?.let { Draft(it, PresignedPut("http://s/$id", emptyMap()), null, 5) })

    @Test
    fun `a job comes back whole after a restart`() = net {
        val draft = Draft(
            Fixtures.TRACK_ID, PresignedPut("http://s/a?x=1", mapOf("Content-Type" to "audio/mpeg")),
            PresignedPut("http://s/c", mapOf("Content-Type" to "image/png")), 1_700_000_000_000, coverSent = true,
        )
        val job = UploadJob("job1", FORM, "jan", UploadStage.Failed, draft, message = "Too large")
        store.put(job)
        val restarted = DataStoreUploadJobStore(dataStore)
        assertEquals(job, restarted.get("job1"))
        assertEquals(listOf(job), restarted.jobs.first())
        assertEquals(Fixtures.TRACK_ID, restarted.get("job1")?.trackId)
    }

    @Test
    fun `an update changes only a job that still exists`() = net {
        store.put(job("job1"))
        assertEquals(UploadStage.Ready, store.update("job1") { it.copy(stage = UploadStage.Ready) }?.stage)
        assertEquals(UploadStage.Ready, store.get("job1")?.stage)
        store.remove("job1")
        assertNull(store.update("job1") { it.copy(stage = UploadStage.Failed) })
        assertEquals(emptyList<UploadJob>(), store.jobs.first())
    }

    @Test
    fun `starting stores a waiting job of the user and queues it`() = net {
        val id = uploads.start(FORM)
        assertEquals("job1", id)
        assertEquals(UploadJob("job1", FORM, "jan", UploadStage.Waiting), store.get("job1"))
        assertEquals(listOf("enqueue job1"), queue.calls.toList())
    }

    @Test
    fun `uploads are the own ones with the newest first`() = net {
        store.put(job("foreign", userId = "eve"))
        uploads.start(FORM)
        uploads.start(FORM)
        assertEquals(listOf("job2", "job1"), uploads.uploads.first().map { it.id })
        user.value = "eve"
        assertEquals(listOf("foreign"), uploads.uploads.first().map { it.id })
        user.value = null
        assertEquals(emptyList<UploadJob>(), uploads.uploads.first())
    }

    @Test
    fun `a retry waits again and is queued`() = net {
        store.put(job("job1", UploadStage.Failed))
        uploads.retry("job1")
        assertEquals(UploadStage.Waiting, store.get("job1")?.stage)
        assertTrue("enqueue job1" in queue.calls)
    }

    @Test
    fun `dismissing stops and forgets the upload`() = net {
        store.put(job("job1", UploadStage.Sending))
        uploads.dismiss("job1")
        assertNull(store.get("job1"))
        assertTrue("cancel job1" in queue.calls)
    }

    @Test
    fun `publishing forgets only the upload of that track`() = net {
        store.put(job("job1", UploadStage.Ready, trackId = Fixtures.TRACK_ID))
        store.put(job("job2", UploadStage.Ready, trackId = Fixtures.TRACK_ID_2))
        uploads.onPublished(Fixtures.TRACK_ID)
        assertEquals(listOf("job2"), store.jobs.first().map { it.id })
    }

    @Test
    fun `resuming goes on with own interrupted uploads only`() = net {
        for (stage in UploadStage.entries) store.put(job("own$stage", stage))
        store.put(job("foreign", UploadStage.Waiting, userId = "eve"))
        uploads.resume()
        assertEquals(
            setOf("enqueue ownWaiting", "enqueue ownSending", "enqueue ownProcessing"),
            queue.calls.toSet(),
        )
    }

    private class RecordingQueue : UploadQueue {
        val calls = CopyOnWriteArrayList<String>()
        override fun enqueue(id: String) { calls += "enqueue $id" }
        override fun cancel(id: String) { calls += "cancel $id" }
    }

    private companion object {
        val FORM = UploadForm(
            "Night", PickedFile("content://a", "night.mp3", null, "audio/mpeg"),
            PickedFile("content://c", "night.png", 100, null), "About", listOf("a", "b"), Visibility.Private,
        )
    }
}

/** Real time, as the code under test may have timeouts of its own around real connections. */
private fun net(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }
