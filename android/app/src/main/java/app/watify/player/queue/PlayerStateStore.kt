package app.watify.player.queue

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.io.IOException

// Trwały stan odtwarzacza — PSP9 w docs/mobile-spec.md.

interface PlayerStateStore {
    /** Odczyt; błąd I/O lub uszkodzone dane → Persisted(). */
    suspend fun load(): Persisted

    /** Zapis (błąd I/O połykany). */
    suspend fun save(p: Persisted)

    suspend fun notificationPermissionAsked(): Boolean

    suspend fun markNotificationPermissionAsked()
}

/** Plik DataStore odtwarzacza (osobny od sesji i ustawień). */
val Context.playerDataStore: DataStore<Preferences> by preferencesDataStore(name = "player")

/** [PlayerStateStore] na DataStore: klucz `state` = JSON z [serialize], klucz `notification_permission_asked`. */
class DataStorePlayerStateStore(private val dataStore: DataStore<Preferences>) : PlayerStateStore {
    override suspend fun load(): Persisted = parsePersisted(read()?.get(STATE))

    override suspend fun save(p: Persisted) {
        val json = serialize(p)
        try {
            dataStore.edit { it[STATE] = json }
        } catch (_: IOException) {
            // Błąd zapisu połykany — odtwarzanie działa dalej, po restarcie wróci poprzedni zapis.
        }
    }

    override suspend fun notificationPermissionAsked(): Boolean = read()?.get(PERMISSION_ASKED) ?: false

    override suspend fun markNotificationPermissionAsked() {
        try {
            dataStore.edit { it[PERMISSION_ASKED] = true }
        } catch (_: IOException) {
            // Najwyżej zapytamy ponownie przy kolejnym uruchomieniu.
        }
    }

    /** Bieżące preferencje albo null przy nieczytelnym pliku (bez kasowania zapisu). */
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
