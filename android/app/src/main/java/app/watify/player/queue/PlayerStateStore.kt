package app.watify.player.queue

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.watify.core.server.ServerData
import java.io.IOException
import kotlinx.coroutines.flow.first

// The stored state of the player.

interface PlayerStateStore {
    /** An I/O failure or damaged data gives Persisted(). */
    suspend fun load(): Persisted

    /** An I/O failure is ignored. */
    suspend fun save(p: Persisted)

    suspend fun notificationPermissionAsked(): Boolean

    suspend fun markNotificationPermissionAsked()
}

/** A file of its own, apart from the session and the settings. */
val Context.playerDataStore: DataStore<Preferences> by preferencesDataStore(name = ServerData.PLAYER)

/** [PlayerStateStore] on DataStore: the key `state` is JSON from [serialize]; also `notification_permission_asked`. */
class DataStorePlayerStateStore(private val dataStore: DataStore<Preferences>) : PlayerStateStore {
    override suspend fun load(): Persisted = parsePersisted(read()?.get(STATE))

    override suspend fun save(p: Persisted) {
        val json = serialize(p)
        try {
            dataStore.edit { it[STATE] = json }
        } catch (_: IOException) {
            // The music goes on; after a restart the earlier state comes back.
        }
    }

    override suspend fun notificationPermissionAsked(): Boolean = read()?.get(PERMISSION_ASKED) ?: false

    override suspend fun markNotificationPermissionAsked() {
        try {
            dataStore.edit { it[PERMISSION_ASKED] = true }
        } catch (_: IOException) {
            // At worst the question comes again at the next start.
        }
    }

    /** The preferences, or null when the file cannot be read (it is not deleted). */
    private suspend fun read(): Preferences? = try {
        dataStore.data.first()
    } catch (_: IOException) {
        null
    }

    private companion object {
        val STATE = stringPreferencesKey("state")
        val PERMISSION_ASKED = booleanPreferencesKey("notification_permission_asked")
    }
}
