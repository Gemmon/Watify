package app.watify.core.session

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.watify.core.server.ServerData
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/** The DataStore file with the encrypted session. */
val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = ServerData.SESSION)

/** [SessionStore] on DataStore; the file only ever holds `cipher.encrypt(json)`. */
class DataStoreSessionStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
) : SessionStore {
    private val _session = MutableStateFlow<StoredSession?>(null)
    override val session: StateFlow<StoredSession?> = _session.asStateFlow()

    // Serialises changes: memory and file agree, and the conditional changes are atomic.
    private val mutex = Mutex()

    override suspend fun load(): StoredSession? = mutex.withLock {
        val stored = try {
            dataStore.data.first()[KEY]
        } catch (_: IOException) {
            // Unreadable for the moment: keep the file and what is in memory.
            return@withLock _session.value
        }
        val read = stored?.let(cipher::decrypt)?.let(::decode)
        if (stored != null && read == null) removeStored()
        _session.value = read
        read
    }

    override suspend fun save(session: StoredSession) {
        mutex.withLock {
            write(session)
            _session.value = session
        }
    }

    override suspend fun replaceTokens(oldRefresh: String, tokens: Tokens): Boolean = mutex.withLock {
        val current = _session.value
        if (current?.tokens?.refresh != oldRefresh) return@withLock false
        val next = current.copy(tokens = tokens)
        try {
            write(next)
        } catch (_: IOException) {
            // The old refresh token is already used up, so the new pair must live on in memory.
        }
        _session.value = next
        true
    }

    override suspend fun updateUser(user: User) {
        mutex.withLock {
            val current = _session.value ?: return@withLock
            if (current.user != null && current.user.id != user.id) return@withLock
            if (current.user == user) return@withLock
            val next = current.copy(user = user)
            try {
                write(next)
            } catch (_: IOException) {
                // Read again from `GET /me` at the next start.
            }
            _session.value = next
        }
    }

    override suspend fun clear() {
        mutex.withLock { clearLocked() }
    }

    override suspend fun clearIfCurrent(refresh: String): Boolean = mutex.withLock {
        if (_session.value?.tokens?.refresh != refresh) return@withLock false
        clearLocked()
        true
    }

    private suspend fun write(session: StoredSession) {
        val encrypted = cipher.encrypt(Json.encodeToString(StoredSession.serializer(), session))
        dataStore.edit { it[KEY] = encrypted }
    }

    private fun decode(json: String): StoredSession? = try {
        Json.decodeFromString(StoredSession.serializer(), json)
    } catch (_: IllegalArgumentException) {
        null
    }

    private suspend fun clearLocked() {
        // Memory first: the next request already goes out without a token.
        _session.value = null
        removeStored()
    }

    private suspend fun removeStored() {
        try {
            dataStore.edit { it.remove(KEY) }
        } catch (_: IOException) {
            // The session in memory is gone either way.
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("session")
    }
}
