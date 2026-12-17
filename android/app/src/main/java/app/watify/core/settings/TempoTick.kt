package app.watify.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whether the tempo slider ticks (D-067); kept on this device only, never sent to the API. */
interface TempoTickStore {
    /** On by default, also before [load]. */
    val on: StateFlow<Boolean>

    /** Reads the stored choice into [on]; on when it is missing or unreadable. */
    suspend fun load(): Boolean

    /** Sets [on] at once, then stores it; a failed write does not undo the choice in memory. */
    suspend fun set(on: Boolean)
}

/** [TempoTickStore] in the settings file: the key `bpm_tick` is `"off"`; without it the slider ticks. */
class DataStoreTempoTickStore(private val dataStore: DataStore<Preferences>) : TempoTickStore {
    private val _on = MutableStateFlow(true)
    override val on: StateFlow<Boolean> = _on.asStateFlow()

    // One read or write at a time, so memory and file end up with the same choice.
    private val mutex = Mutex()

    override suspend fun load(): Boolean = mutex.withLock {
        val stored = try {
            dataStore.data.first()[KEY]
        } catch (_: IOException) {
            null
        }
        (stored != OFF).also { _on.value = it }
    }

    override suspend fun set(on: Boolean) {
        mutex.withLock {
            _on.value = on
            try {
                dataStore.edit { prefs -> if (on) prefs.remove(KEY) else prefs[KEY] = OFF }
            } catch (_: IOException) {
                // After a failed write the earlier choice comes back at the next start.
            }
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("bpm_tick")
        const val OFF = "off"
    }
}
