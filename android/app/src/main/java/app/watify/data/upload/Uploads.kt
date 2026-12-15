package app.watify.data.upload

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.watify.core.server.ServerData
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Every upload of this device in one file; a broken file counts as empty. */
class DataStoreUploadJobStore(private val dataStore: DataStore<Preferences>) : UploadJobStore {
    override val jobs: Flow<List<UploadJob>> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { parse(it[KEY]) }
        .distinctUntilChanged()

    override suspend fun get(id: String): UploadJob? = jobs.first().firstOrNull { it.id == id }

    override suspend fun put(job: UploadJob) = change { jobs -> jobs.filterNot { it.id == job.id } + job }

    override suspend fun update(id: String, change: (UploadJob) -> UploadJob): UploadJob? {
        var changed: UploadJob? = null
        change { jobs -> jobs.map { job -> if (job.id == id) change(job).also { changed = it } else job } }
        return changed
    }

    override suspend fun remove(id: String) = change { jobs -> jobs.filterNot { it.id == id } }

    private suspend fun change(edit: (List<UploadJob>) -> List<UploadJob>) {
        dataStore.edit { it[KEY] = JSON.encodeToString(SERIALIZER, edit(parse(it[KEY]))) }
    }

    private fun parse(json: String?): List<UploadJob> = try {
        if (json == null) emptyList() else JSON.decodeFromString(SERIALIZER, json)
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private companion object {
        val KEY = stringPreferencesKey("jobs")
        val JSON = Json { ignoreUnknownKeys = true }
        val SERIALIZER = ListSerializer(UploadJob.serializer())
    }
}

val Context.uploadsDataStore: DataStore<Preferences> by preferencesDataStore(name = ServerData.UPLOADS)

/** Runs uploads outside the screen that started them. */
interface UploadQueue {
    /** Does nothing for an upload that waits or runs already. */
    fun enqueue(id: String)
    fun cancel(id: String)
}

class DefaultUploadsRepository(
    private val store: UploadJobStore,
    private val queue: UploadQueue,
    private val userId: Flow<String?>,
    /** Job id and percent of the file being sent right now. */
    progress: Flow<Pair<String, Int>?>,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : UploadsRepository {
    override val uploads: Flow<List<UploadJob>> = combine(store.jobs, userId, progress) { jobs, user, sending ->
        jobs.filter { it.userId == user }
            .map { if (it.id == sending?.first) it.copy(percent = sending.second) else it }
            .asReversed()
    }

    override suspend fun start(form: UploadForm): String {
        val id = newId()
        store.put(UploadJob(id = id, form = form, userId = userId.filterNotNull().first()))
        queue.enqueue(id)
        return id
    }

    /** A draft whose file arrived has been used up, so it starts over; any other goes on (U5). */
    override suspend fun retry(id: String) {
        val job = store.update(id) {
            it.copy(stage = UploadStage.Waiting, message = null, draft = it.draft?.takeUnless { d -> d.audioSent })
        }
        if (job != null) queue.enqueue(id)
    }

    override suspend fun dismiss(id: String) {
        queue.cancel(id)
        store.remove(id)
    }

    override suspend fun onPublished(trackId: String) {
        store.jobs.first().filter { it.trackId == trackId }.forEach { store.remove(it.id) }
    }

    override suspend fun resume() {
        val user = userId.first() ?: return
        store.jobs.first()
            .filter { it.userId == user && it.stage in UNFINISHED }
            .forEach { queue.enqueue(it.id) }
    }

    private companion object {
        val UNFINISHED = setOf(UploadStage.Waiting, UploadStage.Sending, UploadStage.Processing)
    }
}
