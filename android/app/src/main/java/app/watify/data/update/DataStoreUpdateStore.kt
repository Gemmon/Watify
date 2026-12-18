package app.watify.data.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [UpdateStore] in the settings file (V2, V5): `update_last_check` is the time of the last answer,
 * `update_later_code` and `update_later_at` the version put off by "Later" and when; ms since the epoch.
 * A file that cannot be read or written means "nothing remembered": the check then simply runs.
 */
class DataStoreUpdateStore(private val dataStore: DataStore<Preferences>) : UpdateStore {
    private val mutex = Mutex()

    override suspend fun load(): UpdateMemory = mutex.withLock {
        try {
            val prefs = dataStore.data.first()
            UpdateMemory(prefs[LAST_CHECK], prefs[LATER_CODE], prefs[LATER_AT])
        } catch (_: IOException) {
            UpdateMemory()
        }
    }

    override suspend fun saveAnswer(at: Long) = write { it[LAST_CHECK] = at }

    override suspend fun saveLater(versionCode: Int, at: Long) = write {
        it[LATER_CODE] = versionCode
        it[LATER_AT] = at
    }

    private suspend fun write(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        mutex.withLock {
            try {
                dataStore.edit(change)
            } catch (_: IOException) {
                // Not remembered: the next start asks again, which costs one request.
            }
        }
    }

    private companion object {
        val LAST_CHECK = longPreferencesKey("update_last_check")
        val LATER_CODE = intPreferencesKey("update_later_code")
        val LATER_AT = longPreferencesKey("update_later_at")
    }
}
