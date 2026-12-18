package app.watify.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinksTest {
    private val web = "https://watify.pages.dev"
    private val id = "01a28428-8135-71e4-ab52-6e219e617039"

    @Test
    fun `a playlist page of the web app opens the playlist`() {
        assertEquals(id, playlistIdFromLink("https://watify.pages.dev/playlists/$id", web))
        assertEquals(id, playlistIdFromLink("https://WATIFY.pages.dev/playlists/${id.uppercase()}/", web))
        assertEquals(id, playlistIdFromLink("https://watify.pages.dev/playlists/$id?utm=x#top", web))
    }

    @Test
    fun `other links are left alone`() {
        assertNull(playlistIdFromLink(null, web))
        assertNull(playlistIdFromLink("https://evil.example/playlists/$id", web))
        assertNull(playlistIdFromLink("http://watify.pages.dev/playlists/$id", web))
        assertNull(playlistIdFromLink("https://watify.pages.dev/tracks/$id", web))
        assertNull(playlistIdFromLink("https://watify.pages.dev/playlists/not-an-id", web))
        assertNull(playlistIdFromLink("https://watify.pages.dev/playlists/$id/more", web))
        assertNull(playlistIdFromLink("::not a link", web))
    }

    @Test
    fun `the shared address is the web page`() {
        assertEquals("https://watify.pages.dev/playlists/$id", playlistLink(id, "https://watify.pages.dev/"))
    }
}
