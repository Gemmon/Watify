package app.watify.data.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the update check remembers (V2, V5) on a temporary file; a reopen stands for a restart of the app. */
class DataStoreUpdateStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val file: File by lazy { File(tmp.root, "settings.preferences_pb") }
    private var job: Job? = null
    private lateinit var dataStore: DataStore<Preferences>

    private suspend fun open(): DataStoreUpdateStore {
        job?.cancelAndJoin()
        val next = Job().also { job = it }
        dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + next), produceFile = { file })
        return DataStoreUpdateStore(dataStore)
    }

    @After
    fun tearDown() {
        runBlocking { job?.cancelAndJoin() }
    }

    @Test
    fun `nothing is remembered at first`() = runBlocking {
        assertEquals(UpdateMemory(), open().load())
    }

    // One write per file in the restart tests: on Windows DataStore's second write to a file often fails
    // with "File rename failed" (KEEP.md), which the store, like the others, swallows.
    @Test
    fun `the answer survives a restart under its key`() = runBlocking {
        open().saveAnswer(1_234L)
        assertEquals(1_234L, dataStore.data.first()[longPreferencesKey("update_last_check")])
        assertEquals(UpdateMemory(lastAnswerAt = 1_234L), open().load())
    }

    @Test
    fun `Later survives a restart under its keys`() = runBlocking {
        open().saveLater(11, 5_678L)
        assertEquals(11, dataStore.data.first()[intPreferencesKey("update_later_code")])
        assertEquals(5_678L, dataStore.data.first()[longPreferencesKey("update_later_at")])
        assertEquals(UpdateMemory(laterVersionCode = 11, laterAt = 5_678L), open().load())
    }

    @Test
    fun `a later answer keeps what Later stored`() = runBlocking {
        val store = open()
        store.saveLater(11, 5L)
        store.saveAnswer(9L)
        assertEquals(UpdateMemory(9L, 11, 5L), store.load())
    }

    @Test
    fun `a choice that was never made stays empty`() = runBlocking {
        val store = open()
        store.saveAnswer(9L)
        assertNull(store.load().laterVersionCode)
    }
}
