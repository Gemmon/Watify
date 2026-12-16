package app.watify.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The tick choice of the tempo slider (D-067) on a temporary file; a reopen stands for a restart of the app. */
class DataStoreTempoTickStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = stringPreferencesKey("bpm_tick")
    private val file: File by lazy { File(tmp.root, "settings.preferences_pb") }
    private var job: Job? = null
    private lateinit var dataStore: DataStore<Preferences>

    private suspend fun open(): DataStoreTempoTickStore {
        job?.cancelAndJoin()
        val next = Job().also { job = it }
        dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + next), produceFile = { file })
        return DataStoreTempoTickStore(dataStore)
    }

    @After
    fun tearDown() {
        runBlocking { job?.cancelAndJoin() }
    }

    @Test
    fun `it ticks by default`() = runBlocking {
        val store = open()
        assertTrue(store.on.value)
        assertTrue(store.load())
    }

    @Test
    fun `turning it off survives a restart`() = runBlocking {
        open().apply { load(); set(false) }
        assertEquals("off", dataStore.data.first()[key])
        val again = open()
        assertTrue("before load it is on", again.on.value)
        assertFalse(again.load())
        assertFalse(again.on.value)
    }

    @Test
    fun `turning it back on removes the key`() = runBlocking {
        open().apply { set(false); set(true) }
        assertFalse(dataStore.data.first().contains(key))
        assertTrue(open().load())
    }
}
