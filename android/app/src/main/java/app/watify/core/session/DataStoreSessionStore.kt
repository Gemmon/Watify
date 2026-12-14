package app.watify.core.session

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

/** Plik DataStore z zaszyfrowanym tokenem. */
val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "session")

/** [SessionStore] na DataStore; zapisuje wyłącznie `cipher.encrypt(token)` pod `session_token`. */
class DataStoreSessionStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
) : SessionStore {
    private val _token = MutableStateFlow<String?>(null)
    override val token: StateFlow<String?> = _token.asStateFlow()

    // Serializuje zmiany: pamięć i plik są zgodne, clearIfCurrent jest atomowe.
    private val mutex = Mutex()

    override suspend fun load(): String? = mutex.withLock {
        val stored = try {
            dataStore.data.first()[KEY]
        } catch (_: IOException) {
            // Chwilowo nieczytelny plik — nie kasujemy, zostaje stan w pamięci.
            return@withLock _token.value
        }
        val plain = stored?.let(cipher::decrypt)
        if (stored != null && plain == null) {
            // Nie da się odszyfrować (np. utracony klucz) — usuwamy bezużyteczny wpis.
            removeStored()
        }
        _token.value = plain
        plain
    }

    override suspend fun save(token: String) {
        mutex.withLock {
            val encrypted = cipher.encrypt(token)
            dataStore.edit { it[KEY] = encrypted }
            _token.value = token
        }
    }

    override suspend fun clear() {
        mutex.withLock { clearLocked() }
    }

    override suspend fun clearIfCurrent(token: String): Boolean = mutex.withLock {
        if (_token.value != token) return@withLock false
        clearLocked()
        true
    }

    private suspend fun clearLocked() {
        // Najpierw pamięć — kolejne żądania od razu idą bez tokenu.
        _token.value = null
        removeStored()
    }

    private suspend fun removeStored() {
        try {
            dataStore.edit { it.remove(KEY) }
        } catch (_: IOException) {
            // Sesja w pamięci i tak jest wyczyszczona.
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("session_token")
    }
}
