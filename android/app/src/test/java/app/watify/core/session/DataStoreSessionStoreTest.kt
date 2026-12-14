package app.watify.core.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import app.watify.fakes.Fixtures
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The session on disk: S2 and the guards behind S8. A second store on the same file stands for a restart. */
class DataStoreSessionStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var file: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var store: DataStoreSessionStore

    @Before
    fun setUp() {
        file = File(folder.root, "session.preferences_pb")
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        store = DataStoreSessionStore(dataStore, ReversingCipher())
    }

    @After
    fun tearDown() = scope.cancel()

    private fun restarted(cipher: TokenCipher = ReversingCipher()) = DataStoreSessionStore(dataStore, cipher)

    @Test
    fun `the tokens and the user come back after a restart`() = net {
        store.load()
        store.save(SESSION)
        assertEquals(SESSION, store.session.value)

        val next = restarted()
        assertNull(next.session.value)
        assertEquals(SESSION, next.load())
        assertEquals(SESSION, next.session.value)
    }

    @Test
    fun `the file holds nothing readable`() = net {
        store.load()
        store.save(SESSION)
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        for (secret in listOf("access-1", "refresh-1", "jan@example.com")) assertFalse(secret, text.contains(secret))
    }

    @Test
    fun `a session that cannot be decrypted is a guest and is removed`() = net {
        store.load()
        store.save(SESSION)
        val keyLost = restarted(ReversingCipher(keyLost = true))
        assertNull(keyLost.load())
        assertNull(keyLost.session.value)
        assertNull("removed from the file", restarted().load())
    }

    @Test
    fun `replacing the pair keeps the user and survives a restart`() = net {
        store.load()
        store.save(SESSION)
        assertTrue(store.replaceTokens("refresh-1", Tokens("access-2", "refresh-2")))
        val expected = StoredSession(Tokens("access-2", "refresh-2"), USER)
        assertEquals(expected, store.session.value)
        assertEquals(expected, restarted().load())
    }

    @Test
    fun `a pair for another refresh token is not stored`() = net {
        store.load()
        store.save(SESSION)
        assertFalse(store.replaceTokens("refresh-0", Tokens("access-2", "refresh-2")))
        assertEquals(SESSION, store.session.value)
        assertEquals(SESSION, restarted().load())
    }

    @Test
    fun `a pair that comes after a logout is not stored`() = net {
        store.load()
        store.save(SESSION)
        store.clear()
        assertFalse(store.replaceTokens("refresh-1", Tokens("access-2", "refresh-2")))
        assertNull(store.session.value)
        assertNull(restarted().load())
    }

    @Test
    fun `clearIfCurrent clears only the session with that refresh token`() = net {
        store.load()
        store.save(SESSION)
        assertFalse(store.clearIfCurrent("refresh-0"))
        assertEquals(SESSION, store.session.value)
        assertTrue(store.clearIfCurrent("refresh-1"))
        assertNull(store.session.value)
        assertNull(restarted().load())
    }

    private class ReversingCipher(private val keyLost: Boolean = false) : TokenCipher {
        override fun encrypt(plain: String): String = plain.reversed()
        override fun decrypt(encoded: String): String? = if (keyLost) null else encoded.reversed()
    }

    private companion object {
        val USER = User(Fixtures.USER_ID, "jan@example.com", "Jan", isAdmin = true, termsAccepted = false)
        val SESSION = StoredSession(Tokens("access-1", "refresh-1"), USER)
    }
}

/** Real time, as the code under test may have timeouts of its own around real connections. */
private fun net(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }
