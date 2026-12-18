package app.watify.core.settings

import app.watify.ui.testing.testString
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** TH1–TH6 w docs/mobile-spec.md — funkcje z `Settings.kt` i `DataStoreSettingsStore` na pliku tymczasowym. */
class DataStoreSettingsStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = stringPreferencesKey("theme")

    private class Opened(val job: Job, val dataStore: DataStore<Preferences>, val store: DataStoreSettingsStore)

    private val file: File by lazy { File(tmp.root, "settings.preferences_pb") }
    private var current: Opened? = null

    /** Otwiera instancję na [file]; poprzednia musi być wcześniej zamknięta ([close]). */
    private fun open(): Opened {
        check(current == null) { "poprzednia instancja DataStore nie została zamknięta" }
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO + job),
            produceFile = { file },
        )
        return Opened(job, dataStore, DataStoreSettingsStore(dataStore)).also { current = it }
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

    // --- funkcje czyste ---

    @Test
    fun `TH1 opcje motywu i ich etykiety`() {
        assertEquals(listOf(ThemeChoice.Light, ThemeChoice.Dark, ThemeChoice.System), THEME_OPTIONS)
        assertEquals("Light", testString(themeLabel(ThemeChoice.Light)))
        assertEquals("Dark", testString(themeLabel(ThemeChoice.Dark)))
        assertEquals("System", testString(themeLabel(ThemeChoice.System)))
    }

    @Test
    fun `TH2 isDarkTheme`() {
        assertFalse(isDarkTheme(ThemeChoice.Light, true))
        assertFalse(isDarkTheme(ThemeChoice.Light, false))
        assertTrue(isDarkTheme(ThemeChoice.Dark, true))
        assertTrue(isDarkTheme(ThemeChoice.Dark, false))
        assertTrue(isDarkTheme(ThemeChoice.System, true))
        assertFalse(isDarkTheme(ThemeChoice.System, false))
    }

    // --- DataStoreSettingsStore ---

    @Test
    fun `TH3 pusty magazyn - przed load null, potem System`() = runBlocking {
        val o = open()
        assertNull(o.store.theme.value)
        assertEquals(ThemeChoice.System, o.store.load())
        assertEquals(ThemeChoice.System, o.store.theme.value)
    }

    @Test
    fun `TH4 setTheme Dark zapisuje dark i przetrwa ponowne otwarcie`() = runBlocking {
        val o = open()
        o.store.load()
        o.store.setTheme(ThemeChoice.Dark)
        assertEquals(ThemeChoice.Dark, o.store.theme.value)
        assertEquals("dark", o.dataStore.data.first()[key])

        val o2 = reopen()
        assertNull("przed load() theme zawsze null", o2.store.theme.value)
        assertEquals(ThemeChoice.Dark, o2.store.load())
        assertEquals(ThemeChoice.Dark, o2.store.theme.value)
    }

    @Test
    fun `TH4 setTheme Light zapisuje light i przetrwa ponowne otwarcie`() = runBlocking {
        val o = open()
        o.store.load()
        o.store.setTheme(ThemeChoice.Light)
        assertEquals(ThemeChoice.Light, o.store.theme.value)
        assertEquals("light", o.dataStore.data.first()[key])

        val o2 = reopen()
        assertEquals(ThemeChoice.Light, o2.store.load())
    }

    @Test
    fun `TH4 setTheme przed load także ustawia wartość od razu`() = runBlocking {
        // LUKA: specyfikacja nie mówi, czy setTheme wolno wołać przed load(); przyjęto, że tak
        // („najpierw pamięć, potem zapis”), a wybór jest widoczny od razu i zapisany.
        val o = open()
        o.store.setTheme(ThemeChoice.Dark)
        assertEquals(ThemeChoice.Dark, o.store.theme.value)
        assertEquals("dark", o.dataStore.data.first()[key])
    }

    @Test
    fun `TH5 setTheme System po Dark usuwa klucz`() = runBlocking {
        val o = open()
        o.store.load()
        o.store.setTheme(ThemeChoice.Dark)
        o.store.setTheme(ThemeChoice.System)
        assertEquals(ThemeChoice.System, o.store.theme.value)
        val prefs = o.dataStore.data.first()
        assertFalse("klucza theme nie powinno być: ${prefs.asMap()}", prefs.contains(key))

        val o2 = reopen()
        assertEquals(ThemeChoice.System, o2.store.load())
        assertFalse(o2.dataStore.data.first().contains(key))
    }

    @Test
    fun `TH6 nieznana wartość w magazynie daje System`() = runBlocking {
        val o = open()
        o.dataStore.edit { it[key] = "blue" }

        val o2 = reopen()
        assertEquals(ThemeChoice.System, o2.store.load())
        assertEquals(ThemeChoice.System, o2.store.theme.value)
    }
}
