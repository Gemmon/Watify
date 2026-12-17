package app.watify.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val MIN_SPEED = 0.5f
const val MAX_SPEED = 2f

/** Within [MIN_SPEED] and [MAX_SPEED], on a 0.01 grid; 1 for anything that is not a number. */
fun clampSpeed(speed: Float): Float {
    if (speed.isNaN() || speed.isInfinite()) return 1f
    return (speed.coerceIn(MIN_SPEED, MAX_SPEED) * 100).roundToInt() / 100f
}

/** "1.10×": always two decimals, so the label does not jump while the slider moves. */
fun formatSpeed(speed: Float): String = "%.2f×".format(java.util.Locale.ROOT, speed)

/** The playback speed (D-085), one for every track; kept on this device only, never sent to the API. */
interface PlaybackSpeedStore {
    /** 1 by default, also before [load]. */
    val speed: StateFlow<Float>

    /** Reads the stored speed into [speed]; 1 when it is missing or unreadable. */
    suspend fun load(): Float

    /** Sets [speed] at once (clamped), then stores it; a failed write does not undo it in memory. */
    suspend fun set(speed: Float)
}

/** [PlaybackSpeedStore] in the settings file: the key `playback_speed`; without it, 1×. */
class DataStorePlaybackSpeedStore(private val dataStore: DataStore<Preferences>) : PlaybackSpeedStore {
    private val _speed = MutableStateFlow(1f)
    override val speed: StateFlow<Float> = _speed.asStateFlow()

    // One read or write at a time, so memory and file end up with the same speed.
    private val mutex = Mutex()

    override suspend fun load(): Float = mutex.withLock {
        val stored = try {
            dataStore.data.first()[KEY]
        } catch (_: IOException) {
            null
        }
        (stored?.let(::clampSpeed) ?: 1f).also { _speed.value = it }
    }

    override suspend fun set(speed: Float) {
        val next = clampSpeed(speed)
        mutex.withLock {
            _speed.value = next
            try {
                dataStore.edit { prefs -> if (next == 1f) prefs.remove(KEY) else prefs[KEY] = next }
            } catch (_: IOException) {
                // After a failed write the earlier speed comes back at the next start.
            }
        }
    }

    private companion object {
        val KEY = floatPreferencesKey("playback_speed")
    }
}
