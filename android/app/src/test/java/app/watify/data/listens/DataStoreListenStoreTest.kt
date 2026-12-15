package app.watify.data.listens

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.watify.fakes.Fixtures
import app.watify.player.ListenEnd
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Events on disk: E5. */
class DataStoreListenStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "listens.preferences_pb") }
    }
    private val store by lazy { DataStoreListenStore(dataStore) }

    @After
    fun tearDown() = scope.cancel()

    private fun event(id: String, user: String = "jan", end: StoredListen.End? = null) =
        StoredListen(id, user, Fixtures.TRACK_ID, "recs:for_you", 1_234, 1_700_000_000_123, end)

    @Test
    fun `events come back whole and in order after a restart`() = net {
        val start = event("e1")
        val end = event("e2", end = StoredListen.End(30_000, ListenEnd.Complete))
        store.add(start)
        store.add(end)
        assertEquals(listOf(start, end), DataStoreListenStore(dataStore).of("jan"))
    }

    @Test
    fun `each user has their own events`() = net {
        store.add(event("e1"))
        store.add(event("e2", user = "eve"))
        assertEquals(listOf("e1"), store.of("jan").map { it.id })
        assertEquals(listOf("e2"), store.of("eve").map { it.id })
        assertEquals(emptyList<StoredListen>(), store.of("nobody"))
    }
}

/** Real time, as the code under test may have timeouts of its own around real connections. */
private fun net(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }
