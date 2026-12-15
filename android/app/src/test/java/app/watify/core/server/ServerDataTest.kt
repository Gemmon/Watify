package app.watify.core.server

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerDataTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val local = "http://localhost:8000/"
    private val remote = "https://watify.pages.dev/api/"

    private fun store(name: String) = File(folder.root, "datastore/$name.preferences_pb")

    private fun writeStores(vararg names: String) = names.forEach { name ->
        store(name).apply { parentFile!!.mkdirs() }.writeText("data")
    }

    @Test
    fun `S14 another API drops the session, queue, uploads and listens, and keeps the settings`() {
        ServerData.forgetIfServerChanged(folder.root, local)
        writeStores("session", "player", "uploads", "listens", "settings")

        assertTrue(ServerData.forgetIfServerChanged(folder.root, remote))

        listOf("session", "player", "uploads", "listens").forEach { assertFalse(it, store(it).exists()) }
        assertTrue(store("settings").exists())
    }

    @Test
    fun `S14 the same API keeps everything`() {
        ServerData.forgetIfServerChanged(folder.root, remote)
        writeStores("session", "player")

        assertFalse(ServerData.forgetIfServerChanged(folder.root, remote))

        assertTrue(store("session").exists())
        assertTrue(store("player").exists())
    }

    @Test
    fun `S14 stores from before the marker count as another API`() {
        writeStores("player")

        assertTrue(ServerData.forgetIfServerChanged(folder.root, remote))

        assertFalse(store("player").exists())
        assertEquals(remote, File(folder.root, "api_base_url").readText())
    }

    @Test
    fun `S14 the names are the ones the stores are made with`() {
        assertEquals(
            listOf("session", "player", "uploads", "listens"),
            listOf(ServerData.SESSION, ServerData.PLAYER, ServerData.UPLOADS, ServerData.LISTENS),
        )
    }
}
