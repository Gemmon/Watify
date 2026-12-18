package app.watify.data.listens

import android.content.Context
import androidx.compose.material.icons.filled.Close
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.watify.WatifyApp
import app.watify.api.apis.EngagementApi
import app.watify.api.models.EndReason
import app.watify.api.models.ListenBatch
import app.watify.api.models.ListenEvent
import app.watify.api.models.ListenEventType
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.network.Network
import app.watify.core.network.apiCall
import app.watify.core.server.ServerData
import app.watify.data.parseUuid
import app.watify.player.ListenEnd
import app.watify.player.ListenSink
import app.watify.player.queue.QueueTrack
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** One event on disk. Its [id] stays the same however often it is sent (E5). */
@Serializable
data class StoredListen(
    val id: String,
    val userId: String,
    val trackId: String,
    val source: String,
    val positionMs: Long,
    val occurredAtMillis: Long,
    /** null for the start of a listen. */
    val end: End? = null,
) {
    @Serializable
    data class End(val listenedMs: Long, val reason: ListenEnd)
}

interface ListenStore {
    suspend fun add(event: StoredListen)
    suspend fun of(userId: String): List<StoredListen>
    suspend fun remove(ids: Set<String>)
    suspend fun clear()
}

val Context.listensDataStore: DataStore<Preferences> by preferencesDataStore(name = ServerData.LISTENS)

class DataStoreListenStore(private val dataStore: DataStore<Preferences>) : ListenStore {
    // Oldest out: after weeks without a network the newest ones matter more.
    override suspend fun add(event: StoredListen) = change { (it + event).takeLast(MAX_STORED) }

    override suspend fun of(userId: String): List<StoredListen> = try {
        read(dataStore.data.first()[KEY]).filter { it.userId == userId }
    } catch (_: IOException) {
        emptyList()
    }

    override suspend fun remove(ids: Set<String>) = change { events -> events.filterNot { it.id in ids } }
    override suspend fun clear() = change { emptyList() }

    private suspend fun change(edit: (List<StoredListen>) -> List<StoredListen>) {
        try {
            dataStore.edit { it[KEY] = Json.encodeToString(SERIALIZER, edit(read(it[KEY]))) }
        } catch (_: IOException) {
            // Losing a statistic is better than disturbing playback.
        }
    }

    private fun read(json: String?): List<StoredListen> = try {
        json?.let { Json.decodeFromString(SERIALIZER, it) }.orEmpty()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private companion object {
        const val MAX_STORED = 2_000
        val KEY = stringPreferencesKey("events")
        val SERIALIZER = ListSerializer(StoredListen.serializer())
    }
}

/** Sends stored events in batches (E6). */
class ListenSender(private val api: EngagementApi, private val store: ListenStore) {
    private val mutex = Mutex()

    /** False when something is left to try again later. */
    suspend fun flush(userId: String): Boolean = mutex.withLock {
        while (true) {
            val batch = store.of(userId).take(MAX_BATCH)
            if (batch.isEmpty()) return@withLock true
            val events = batch.mapNotNull { it.toApi() }
            val result = if (events.isEmpty()) {
                ApiResult.Success(Unit)
            } else {
                apiCall { api.recordListens(ListenBatch(events)) }
            }
            if (result is ApiResult.Failure && result.failure.isTemporary()) return@withLock false
            store.remove(batch.mapTo(HashSet()) { it.id })
        }
        @Suppress("UNREACHABLE_CODE")
        true
    }

    private fun ApiFailure.isTemporary(): Boolean = when (this) {
        ApiFailure.Network -> true
        is ApiFailure.Unexpected -> false
        is ApiFailure.Http -> status !in 400..499 || status in setOf(401, 408, 429)
    }

    private fun StoredListen.toApi(): ListenEvent? {
        return ListenEvent(
            clientEventId = parseUuid(id) ?: return null,
            event = if (end == null) ListenEventType.START else ListenEventType.END,
            occurredAt = Instant.ofEpochMilli(occurredAtMillis).atOffset(ZoneOffset.UTC),
            positionMs = positionMs.toApiInt(),
            source = source,
            trackId = parseUuid(trackId) ?: return null,
            listenedMs = end?.listenedMs?.toApiInt(),
            reason = when (end?.reason) {
                null -> null
                ListenEnd.Complete -> EndReason.COMPLETE
                ListenEnd.Skip -> EndReason.SKIP
                ListenEnd.Stop -> EndReason.STOP
                ListenEnd.Close -> EndReason.CLOSE
            },
        )
    }

    private fun Long.toApiInt(): Int = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    companion object {
        const val MAX_BATCH = 100
    }
}

/** Stores every event first, then sends soon; what fails is left to [ListenWorker]. */
class ListenRecorder(
    private val store: ListenStore,
    private val sender: ListenSender,
    private val currentUser: () -> String?,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val sendLater: () -> Unit,
) : ListenSink {
    private var sendJob: Job? = null

    /** Asked to send while [sendJob] was running: it may have looked at the store for the last time. */
    private var sendAgain = false
    private val writes = Mutex()

    /** Events on their way to the disk; [finish] waits for them. */
    private val pending = ConcurrentHashMap.newKeySet<Job>()

    override fun userId(): String? = currentUser()

    override fun start(userId: String, track: QueueTrack, positionMs: Long) = store(userId, track, positionMs, null)

    override fun end(userId: String, track: QueueTrack, positionMs: Long, listenedMs: Long, reason: ListenEnd) =
        store(userId, track, positionMs, StoredListen.End(listenedMs, reason))

    private fun store(userId: String, track: QueueTrack, positionMs: Long, end: StoredListen.End?) {
        val event = StoredListen(
            id = UUID.randomUUID().toString(),
            userId = userId,
            trackId = track.id,
            source = track.listenSource,
            positionMs = positionMs,
            occurredAtMillis = clock.nowMillis(),
            end = end,
        )
        val job = scope.launch(start = CoroutineStart.LAZY) {
            writes.withLock { store.add(event) }
            sendSoon()
        }
        pending += job
        job.invokeOnCompletion { pending -= job }
        job.start()
    }

    /** Also at the start of the app, for events a closed process left behind. */
    @Synchronized
    fun sendSoon() {
        if (sendJob?.isActive == true) {
            sendAgain = true
            return
        }
        sendAgain = false
        sendJob = scope.launch {
            do {
                delay(SEND_DELAY_MS)
                currentUser()?.let { user -> if (!sender.flush(user)) sendLater() }
            } while (askedAgain())
        }
    }

    /** Ends the job in the same step when nobody asked, so no request falls between the check and the end. */
    @Synchronized
    private fun askedAgain(): Boolean {
        if (!sendAgain) sendJob = null
        return sendAgain.also { sendAgain = false }
    }

    /** Before the tokens go: sends what is there and drops the rest (E7). */
    suspend fun finish() {
        pending.toList().joinAll()
        currentUser()?.let { user -> writes.withLock { sender.flush(user) } }
        store.clear()
    }

    private companion object {
        const val SEND_DELAY_MS = 1_000L
    }
}

/** Sends events that could not go out at once, when there is a network again. */
class ListenWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as WatifyApp).container
        val user = container.awaitUserId() ?: return Result.success()
        return if (container.listenSender.flush(user)) Result.success() else Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "listens",
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<ListenWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build(),
            )
        }
    }
}
