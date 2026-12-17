package app.watify.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The playback speed (D-083) on a temporary file; a reopen stands for a restart of the app. */
class DataStorePlaybackSpeedStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = floatPreferencesKey("playback_speed")
    private val file: File by lazy { File(tmp.root, "settings.preferences_pb") }
    private var job: Job? = null
    private lateinit var dataStore: DataStore<Preferences>

    private suspend fun open(): DataStorePlaybackSpeedStore {
        job?.cancelAndJoin()
        val next = Job().also { job = it }
        dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + next), produceFile = { file })
        return DataStorePlaybackSpeedStore(dataStore)
    }

    @After
    fun tearDown() {
        runBlocking { job?.cancelAndJoin() }
    }

    @Test
    fun `it plays at 1x by default`() = runBlocking {
        val store = open()
        assertEquals(1f, store.speed.value)
        assertEquals(1f, store.load())
    }

    @Test
    fun `a speed survives a restart`() = runBlocking {
        open().apply { load(); set(1.25f) }
        assertEquals(1.25f, dataStore.data.first()[key])
        val again = open()
        assertEquals("before load it is 1x", 1f, again.speed.value)
        assertEquals(1.25f, again.load())
        assertEquals(1.25f, again.speed.value)
    }

    @Test
    fun `back to 1x removes the key, and a speed out of range is clamped`() = runBlocking {
        val store = open()
        store.set(1.5f)
        store.set(1f)
        assertFalse(dataStore.data.first().contains(key))
        store.set(5f)
        assertEquals(2f, store.speed.value)
        dataStore.edit { it[key] = 0.1f }
        assertEquals(0.5f, open().load())
    }

    @Test
    fun `speeds sit on a 0_01 grid and read with two decimals`() {
        assertEquals(1.1f, clampSpeed(1.104f))
        assertEquals(0.57f, clampSpeed(0.57f))
        assertEquals(1f, clampSpeed(Float.NaN))
        assertEquals("1.10×", formatSpeed(1.1f))
    }
}
