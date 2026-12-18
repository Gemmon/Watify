package app.watify.data.upload

import app.watify.live.MemoryJobStore
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmbeddedCoversTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val directory by lazy { File(folder.root, "covers") }
    private val store = MemoryJobStore()
    private val audio = PickedFile("content://audio", "a.mp3", 1000, "audio/mpeg")
    private val picture = byteArrayOf(1, 2, 3)

    private fun covers(picture: ByteArray? = this.picture, type: String? = "image/jpeg") =
        EmbeddedCovers(directory, store, read = { picture }, typeOf = { type })

    private fun files() = directory.listFiles().orEmpty().toList()

    @Test
    fun `a found cover becomes a file that can be sent`() = runTest {
        val cover = covers().find(audio)!!
        val file = files().single()
        assertArrayEquals(picture, file.readBytes())
        assertEquals(PickedFile("file://${file.path}", file.name, 3, "image/jpeg"), cover)
    }

    @Test
    fun `no picture, a damaged one, another format or a too large one gives nothing`() = runTest {
        assertNull(covers(picture = null).find(audio))
        assertNull(covers(type = null).find(audio))
        assertNull(covers(type = "image/gif").find(audio))
        assertNull(covers(picture = ByteArray(EmbeddedCovers.MAX_COVER_BYTES.toInt() + 1)).find(audio))
        assertTrue(files().isEmpty())
    }

    @Test
    fun `covers stay while an upload needs them`() = runTest {
        val kept = covers().find(audio)!!
        store.put(UploadJob("job1", UploadForm("Song", audio, kept), userId = "u1"))
        covers().find(audio)
        val last = covers().find(audio)!!
        assertEquals(setOf(kept.name, last.name), files().map { it.name }.toSet())
        store.remove("job1")
        covers(picture = null).find(audio)
        assertTrue(files().isEmpty())
    }
}
