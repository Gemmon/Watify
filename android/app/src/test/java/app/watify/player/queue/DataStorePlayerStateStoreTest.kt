package app.watify.player.queue

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.watify.ui.testing.qt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** PSP9 w docs/mobile-spec.md — `DataStorePlayerStateStore` na pliku tymczasowym (wzór: DataStoreSettingsStoreTest). */
class DataStorePlayerStateStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Opened(val job: Job, val dataStore: DataStore<Preferences>, val store: DataStorePlayerStateStore)

    private val file: File by lazy { File(tmp.root, "player.preferences_pb") }
    private var current: Opened? = null

    private fun open(): Opened {
        check(current == null) { "poprzednia instancja DataStore nie została zamknięta" }
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO + job),
            produceFile = { file },
        )
        return Opened(job, dataStore, DataStorePlayerStateStore(dataStore)).also { current = it }
    }

    private suspend fun close() {
        current?.job?.cancelAndJoin()
        current = null
    }

    private suspend fun reopen(): Opened {
        close()
        return open()
    }

    @After
    fun tearDown() = runBlocking { close() }

    private val sample = Persisted(
        queue = QueueState(listOf(qt("a", 12.5), qt("b", null), qt("c")), 1),
        positionMs = 42_000,
        volume = 1f,
        source = QueueSource.Playlist("p1"),
        manual = listOf("uc"),
    )

    @Test
    fun `PSP9 load bez zapisu daje Persisted()`() = runBlocking {
        val o = open()
        assertEquals(Persisted(), o.store.load())
    }

    @Test
    fun `PSP9 save i load w nowym store na tym samym pliku`() = runBlocking {
        val o = open()
        o.store.save(sample)
        assertEquals(sample, o.store.load())

        val o2 = reopen()
        assertEquals(sample, o2.store.load())
    }

    @Test
    fun `PSP9 kolejny save nadpisuje poprzedni`() = runBlocking {
        val o = open()
        o.store.save(sample)
        val second = Persisted(queue = QueueState(listOf(qt("x")), 0), positionMs = 1_000)
        o.store.save(second)

        val o2 = reopen()
        assertEquals(second, o2.store.load())
    }

    @Test
    fun `PSP9 flaga uprawnienia do powiadomien`() = runBlocking {
        val o = open()
        assertFalse(o.store.notificationPermissionAsked())
        o.store.markNotificationPermissionAsked()
        assertTrue(o.store.notificationPermissionAsked())

        val o2 = reopen()
        assertTrue(o2.store.notificationPermissionAsked())
    }

    @Test
    fun `PSP9 klucze DataStore - state z JSON i notification_permission_asked`() = runBlocking {
        val o = open()
        o.store.save(sample)
        o.store.markNotificationPermissionAsked()
        val prefs = o.dataStore.data.first()
        val raw = prefs[stringPreferencesKey("state")]
        assertNotNull("brak klucza state: ${prefs.asMap()}", raw)
        assertEquals(sample, parsePersisted(raw))
        assertEquals(true, prefs[booleanPreferencesKey("notification_permission_asked")])
    }

    @Test
    fun `PSP9 load czyta JSON zapisany pod kluczem state`() = runBlocking {
        val o = open()
        o.dataStore.edit { it[stringPreferencesKey("state")] = serialize(sample) }
        assertEquals(sample, o.store.load())
        o.dataStore.edit { it[booleanPreferencesKey("notification_permission_asked")] = true }
        assertTrue(o.store.notificationPermissionAsked())
    }

    @Test
    fun `PSP9 uszkodzony JSON pod kluczem state daje Persisted()`() = runBlocking {
        val o = open()
        o.dataStore.edit { it[stringPreferencesKey("state")] = "{zepsute" }
        assertEquals(Persisted(), o.store.load())
    }

    @Test
    fun `PSP9 flaga uprawnienia nie wplywa na stan i odwrotnie`() = runBlocking {
        val o = open()
        o.store.save(sample)
        assertFalse(o.store.notificationPermissionAsked())
        o.store.markNotificationPermissionAsked()

        val o2 = reopen()
        assertEquals(sample, o2.store.load())
        assertTrue(o2.store.notificationPermissionAsked())
    }
}
