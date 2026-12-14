package app.watify.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

// Ustawienia aplikacji (motyw) — TH w docs/mobile-spec.md. Zwykły DataStore, bez szyfrowania.

/** Wybór motywu; domyślnie [System]. */
enum class ThemeChoice { Light, Dark, System }

/** Kolejność w menu: Jasny, Ciemny, Systemowy. */
val THEME_OPTIONS: List<ThemeChoice> = listOf(ThemeChoice.Light, ThemeChoice.Dark, ThemeChoice.System)

/** „Jasny” / „Ciemny” / „Systemowy”. */
fun themeLabel(choice: ThemeChoice): String = when (choice) {
    ThemeChoice.Light -> "Jasny"
    ThemeChoice.Dark -> "Ciemny"
    ThemeChoice.System -> "Systemowy"
}

/** Czy stosować ciemny motyw dla [choice] przy preferencji systemu [systemDark]. */
fun isDarkTheme(choice: ThemeChoice, systemDark: Boolean): Boolean = when (choice) {
    ThemeChoice.Light -> false
    ThemeChoice.Dark -> true
    ThemeChoice.System -> systemDark
}

interface SettingsStore {
    /** Bieżący wybór; null przed pierwszym [load]. */
    val theme: StateFlow<ThemeChoice?>

    /** Wczytuje zapisany wybór do [theme] i go zwraca (brak / nieznana wartość / błąd odczytu → System). */
    suspend fun load(): ThemeChoice

    /** Ustawia [theme] od razu, potem zapisuje (błąd zapisu nie cofa wyboru w pamięci). */
    suspend fun setTheme(choice: ThemeChoice)
}

/** Plik DataStore ustawień (osobny od sesji). */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** [SettingsStore] na DataStore: klucz `theme` = `"light"` / `"dark"`; System = brak klucza. */
class DataStoreSettingsStore(private val dataStore: DataStore<Preferences>) : SettingsStore {
    private val _theme = MutableStateFlow<ThemeChoice?>(null)
    override val theme: StateFlow<ThemeChoice?> = _theme.asStateFlow()

    // Serializuje odczyt i zapisy: pamięć i plik kończą z tym samym (ostatnim) wyborem.
    private val mutex = Mutex()

    override suspend fun load(): ThemeChoice = mutex.withLock {
        val stored = try {
            dataStore.data.first()[KEY]
        } catch (_: IOException) {
            null // Nieczytelny plik → System (TH3), bez kasowania zapisu.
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
            // Najpierw pamięć — motyw zmienia się od razu, niezależnie od zapisu.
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
                // Błąd zapisu nie cofa wyboru w pamięci; po restarcie wróci poprzedni zapis.
            }
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("theme")
        const val LIGHT = "light"
        const val DARK = "dark"
    }
}
