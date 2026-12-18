package app.watify.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.watify.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

// Settings of the app (the theme) in a plain DataStore.

/** The theme; [System] by default. */
enum class ThemeChoice { Light, Dark, System }

/** The order in the menu. */
val THEME_OPTIONS: List<ThemeChoice> = listOf(ThemeChoice.Light, ThemeChoice.Dark, ThemeChoice.System)

/** What the menu calls [choice]. */
fun themeLabel(choice: ThemeChoice): Int = when (choice) {
    ThemeChoice.Light -> R.string.theme_light
    ThemeChoice.Dark -> R.string.theme_dark
    ThemeChoice.System -> R.string.theme_system
}

/** Whether [choice] means dark when the system preference is [systemDark]. */
fun isDarkTheme(choice: ThemeChoice, systemDark: Boolean): Boolean = when (choice) {
    ThemeChoice.Light -> false
    ThemeChoice.Dark -> true
    ThemeChoice.System -> systemDark
}

interface SettingsStore {
    /** The current choice; null before the first [load]. */
    val theme: StateFlow<ThemeChoice?>

    /** Reads the stored choice into [theme] and returns it; System when it is missing, unknown or unreadable. */
    suspend fun load(): ThemeChoice

    /** Sets [theme] at once, then stores it; a failed write does not undo the choice in memory. */
    suspend fun setTheme(choice: ThemeChoice)
}

/** A file of its own, apart from the session. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** [SettingsStore] on DataStore: the key `theme` is `"light"` or `"dark"`; without it: System. */
class DataStoreSettingsStore(private val dataStore: DataStore<Preferences>) : SettingsStore {
    private val _theme = MutableStateFlow<ThemeChoice?>(null)
    override val theme: StateFlow<ThemeChoice?> = _theme.asStateFlow()

    // One read or write at a time, so memory and file end up with the same choice.
    private val mutex = Mutex()

    override suspend fun load(): ThemeChoice = mutex.withLock {
        val stored = try {
            dataStore.data.first()[KEY]
        } catch (_: IOException) {
            null // An unreadable file means System; it is not deleted.
        }
        val choice = when (stored) {
            LIGHT -> ThemeChoice.Light
            DARK -> ThemeChoice.Dark
            else -> ThemeChoice.System
        }
        _theme.value = choice
        choice
    }

    override suspend fun setTheme(choice: ThemeChoice) {
        mutex.withLock {
            // Memory first: the theme changes at once, whatever happens to the write.
            _theme.value = choice
            try {
                dataStore.edit { prefs ->
                    when (choice) {
                        ThemeChoice.Light -> prefs[KEY] = LIGHT
                        ThemeChoice.Dark -> prefs[KEY] = DARK
                        ThemeChoice.System -> prefs.remove(KEY)
                    }
                }
            } catch (_: IOException) {
                // After a failed write the earlier choice comes back at the next start.
            }
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("theme")
        const val LIGHT = "light"
        const val DARK = "dark"
    }
}
