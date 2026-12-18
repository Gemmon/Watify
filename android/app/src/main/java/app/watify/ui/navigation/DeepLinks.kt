package app.watify.ui.navigation

import java.net.URI
import java.net.URISyntaxException

private val PLAYLIST_PATH = Regex("^/playlists/([0-9a-fA-F-]{36})/?$")

/**
 * The playlist a shared link points at (D-087), or null when the link is not one of the web
 * app's playlist pages: `https://<web host>/playlists/<id>`, as the web's "Copy link" and the
 * app's "Share" make it.
 */
fun playlistIdFromLink(link: String?, webBaseUrl: String): String? {
    if (link == null) return null
    return try {
        val uri = URI(link)
        val web = URI(webBaseUrl)
        if (!uri.scheme.equals(web.scheme, ignoreCase = true)) return null
        if (!uri.host.equals(web.host, ignoreCase = true)) return null
        PLAYLIST_PATH.find(uri.path.orEmpty())?.groupValues?.get(1)?.lowercase()
    } catch (_: URISyntaxException) {
        null
    }
}

/** The address to share for a playlist: its page in the web app. */
fun playlistLink(playlistId: String, webBaseUrl: String): String = "${webBaseUrl.trimEnd('/')}/playlists/$playlistId"
