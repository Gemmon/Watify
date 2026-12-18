package app.watify.ui.menu

import app.watify.ui.common.PagedState
import app.watify.ui.testing.playlist
import org.junit.Assert.assertEquals
import org.junit.Test

/** Rule M4: the playlists in the drawer. */
class MenuPlaylistsTest {
    private fun playlists(count: Int) = List(count) { playlist("p$it") }

    @Test
    fun `the first eight are listed and all are counted`() {
        val all = playlists(11)
        assertEquals(MenuPlaylists.Shown(all.take(8), 11), menuPlaylists(PagedState(items = all)))
    }

    @Test
    fun `removed playlists are neither listed nor counted`() {
        val all = listOf(playlist("gone", isRemoved = true)) + playlists(8)
        assertEquals(MenuPlaylists.Shown(all.drop(1), 8), menuPlaylists(PagedState(items = all)))
    }

    @Test
    fun `nothing is shown while loading or without playlists`() {
        assertEquals(MenuPlaylists.Hidden, menuPlaylists(PagedState(isLoading = true)))
        assertEquals(MenuPlaylists.Hidden, menuPlaylists(PagedState(endReached = true)))
        val removed = listOf(playlist(isRemoved = true))
        assertEquals(MenuPlaylists.Hidden, menuPlaylists(PagedState(items = removed, error = "No network")))
    }

    @Test
    fun `an error shows only when there is no older list`() {
        assertEquals(MenuPlaylists.Failed, menuPlaylists(PagedState(error = "No network")))
        val old = playlists(2)
        assertEquals(MenuPlaylists.Shown(old, 2), menuPlaylists(PagedState(items = old, error = "No network")))
    }
}
