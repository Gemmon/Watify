package app.watify.core.server

import java.io.File

/**
 * What the app keeps on the device that belongs to one API (S14): the session, the player's queue,
 * uploads in progress and listens not yet sent. A build for another API (`-Pwatify.apiUrl`) must
 * not carry them over: the tokens are refused there, and the ids of tracks and drafts are not
 * known there. The theme, and caches keyed by URL or id, stay.
 */
object ServerData {
    const val SESSION = "session"
    const val PLAYER = "player"
    const val UPLOADS = "uploads"
    const val LISTENS = "listens"

    private val STORES = listOf(SESSION, PLAYER, UPLOADS, LISTENS)

    /** The file under `filesDir` that names the API the stores were written for. */
    private const val MARKER = "api_base_url"

    /**
     * Drops the stores when they were written for another API than [apiBaseUrl], or for an
     * unknown one (installs from before the marker), then records [apiBaseUrl]. Call before
     * anything reads the stores: [app.watify.WatifyApp.onCreate] does, before the container.
     * Returns whether the stores were dropped. Never throws: at worst the check runs again.
     */
    fun forgetIfServerChanged(filesDir: File, apiBaseUrl: String): Boolean {
        val marker = File(filesDir, MARKER)
        val known = try {
            marker.takeIf { it.isFile }?.readText()
        } catch (_: Exception) {
            null
        }
        if (known == apiBaseUrl) return false
        STORES.forEach { File(filesDir, "datastore/$it.preferences_pb").delete() }
        try {
            marker.writeText(apiBaseUrl)
        } catch (_: Exception) {
            // The stores are empty now; the next start drops them again, which loses nothing.
        }
        return true
    }
}
