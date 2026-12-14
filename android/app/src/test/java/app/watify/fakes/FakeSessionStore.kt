package app.watify.fakes

import app.watify.core.session.SessionStore
import app.watify.core.session.StoredSession
import app.watify.core.session.Tokens
import app.watify.core.session.User
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [SessionStore] in memory, safe to use from the threads of OkHttp. [persisted] is what is on disk;
 * [session] stays null until [load], unless [loaded] is true.
 */
class FakeSessionStore(persisted: StoredSession? = null, loaded: Boolean = true) : SessionStore {
    private val lock = Any()
    private val _session = MutableStateFlow(if (loaded) persisted else null)
    override val session: StateFlow<StoredSession?> = _session.asStateFlow()

    @Volatile
    var persisted: StoredSession? = persisted
        private set

    @Volatile
    var loadCalls = 0
        private set

    /** Every pair that was stored, in order. */
    val storedTokens = mutableListOf<Tokens>()

    private fun put(value: StoredSession?) {
        persisted = value
        _session.value = value
        value?.let { if (storedTokens.lastOrNull() != it.tokens) storedTokens += it.tokens }
    }

    override suspend fun load(): StoredSession? = synchronized(lock) {
        loadCalls++
        _session.value = persisted
        persisted
    }

    override suspend fun save(session: StoredSession) = synchronized(lock) { put(session) }

    override suspend fun replaceTokens(oldRefresh: String, tokens: Tokens): Boolean = synchronized(lock) {
        val current = persisted ?: return@synchronized false
        if (current.tokens.refresh != oldRefresh) return@synchronized false
        put(current.copy(tokens = tokens))
        true
    }

    override suspend fun updateUser(user: User) = synchronized(lock) {
        val current = persisted
        if (current != null && (current.user == null || current.user?.id == user.id)) put(current.copy(user = user))
    }

    override suspend fun clear() = synchronized(lock) { put(null) }

    override suspend fun clearIfCurrent(refresh: String): Boolean = synchronized(lock) {
        (persisted?.tokens?.refresh == refresh).also { if (it) put(null) }
    }
}
