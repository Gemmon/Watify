package app.watify.core.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** SS1–SS6 w docs/mobile-spec.md — DataStore na pliku tymczasowym, fałszywy szyfr. */
class DataStoreSessionStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = stringPreferencesKey("session_token")

    /** Odwracalny „szyfr”; [broken] = utracony klucz (decrypt zawsze null). */
    private class FakeTokenCipher(private val broken: Boolean = false) : TokenCipher {
        override fun encrypt(plain: String): String = "enc:" + plain.reversed()
        override fun decrypt(encoded: String): String? =
            if (broken || !encoded.startsWith("enc:")) null else encoded.removePrefix("enc:").reversed()
    }

    private class Opened(val job: Job, val dataStore: DataStore<Preferences>, val store: DataStoreSessionStore)

    private val file: File by lazy { File(tmp.root, "session.preferences_pb") }
    private var current: Opened? = null

    /** Otwiera instancję na [file]; poprzednia musi być wcześniej zamknięta ([close]). */
    private fun open(cipher: TokenCipher = FakeTokenCipher()): Opened {
        check(current == null) { "poprzednia instancja DataStore nie została zamknięta" }
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO + job),
            produceFile = { file },
        )
        return Opened(job, dataStore, DataStoreSessionStore(dataStore, cipher)).also { current = it }
    }

    /** Zamyka bieżącą instancję (anuluje jej zakres), żeby można było otworzyć plik ponownie. */
    private suspend fun close() {
        current?.job?.cancelAndJoin()
        current = null
    }

    private suspend fun reopen(cipher: TokenCipher = FakeTokenCipher()): Opened {
        close()
        return open(cipher)
    }

    @After
    fun tearDown() = runBlocking { close() }

    @Test
    fun `SS1 pusty magazyn - load null i token null`() = runBlocking {
        val o = open()
        assertNull(o.store.token.value)
        assertNull(o.store.load())
        assertNull(o.store.token.value)
    }

    @Test
    fun `SS2 save ustawia token i przetrwa ponowne otwarcie`() = runBlocking {
        val o = open()
        o.store.load()
        o.store.save("abc")
        assertEquals("abc", o.store.token.value)

        val o2 = reopen()
        assertNull("przed load() token zawsze null", o2.store.token.value)
        assertEquals("abc", o2.store.load())
        assertEquals("abc", o2.store.token.value)
    }

    @Test
    fun `SS3 w preferencjach zapisany jest zaszyfrowany token`() = runBlocking {
        val cipher = FakeTokenCipher()
        val o = open(cipher)
        o.store.load()
        o.store.save("abc")

        val stored = o.dataStore.data.first()[key]
        assertEquals(cipher.encrypt("abc"), stored)
        assertNotEquals("abc", stored)
    }

    @Test
    fun `SS4 clear czyści token także po ponownym otwarciu`() = runBlocking {
        val o = open()
        o.store.load()
        o.store.save("abc")
        o.store.clear()
        assertNull(o.store.token.value)

        val o2 = reopen()
        assertNull(o2.store.load())
        assertNull(o2.dataStore.data.first()[key])
    }

    @Test
    fun `SS5 clearIfCurrent z bieżącym tokenem czyści`() = runBlocking {
        val o = open()
        o.store.load()
        o.store.save("abc")

        assertTrue(o.store.clearIfCurrent("abc"))
        assertNull(o.store.token.value)
        assertNull(o.dataStore.data.first()[key])

        val o2 = reopen()
        assertNull(o2.store.load())
    }

    @Test
    fun `SS5 clearIfCurrent z innym tokenem nic nie zmienia`() = runBlocking {
        val cipher = FakeTokenCipher()
        val o = open(cipher)
        o.store.load()
        o.store.save("abc")

        assertFalse(o.store.clearIfCurrent("inny"))
        assertEquals("abc", o.store.token.value)
        assertEquals(cipher.encrypt("abc"), o.dataStore.data.first()[key])

        val o2 = reopen()
        assertEquals("abc", o2.store.load())
    }

    @Test
    fun `SS6 nieodszyfrowalny wpis - load null i wpis usunięty`() = runBlocking {
        val o = open(FakeTokenCipher())
        o.store.load()
        o.store.save("abc")

        val o2 = reopen(FakeTokenCipher(broken = true))
        assertNull(o2.store.load())
        assertNull(o2.store.token.value)
        assertNull(o2.dataStore.data.first()[key])
    }
}
