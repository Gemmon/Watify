package app.watify.fakes

import app.watify.core.session.SessionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [SessionStore] w pamięci, bezpieczny wątkowo (interceptor działa na wątkach OkHttp).
 *
 * [persisted] — „trwały magazyn”; [token] — stan w pamięci. Zgodnie z kontraktem przed [load]
 * `token` jest null, chyba że [loaded] = true (magazyn już wczytany).
 */
class FakeSessionStore(persisted: String? = null, loaded: Boolean = true) : SessionStore {
    private val lock = Any()
    private val _token = MutableStateFlow(if (loaded) persisted else null)
    override val token: StateFlow<String?> = _token.asStateFlow()

    @Volatile
    var persisted: String? = persisted
        private set

    @Volatile var loadCalls = 0
        private set
    @Volatile var saveCalls = 0
        private set
    @Volatile var clearCalls = 0
        private set
    @Volatile var clearIfCurrentCalls = 0
        private set
    /** Liczba wywołań clearIfCurrent, które faktycznie wyczyściły token. */
    @Volatile var clearIfCurrentSuccesses = 0
        private set

    /** Liczba wszystkich zmian magazynu (save, clear, udane clearIfCurrent). */
    val mutations: Int get() = saveCalls + clearCalls + clearIfCurrentSuccesses

    override suspend fun load(): String? = synchronized(lock) {
        loadCalls++
        _token.value = persisted
        persisted
    }

    override suspend fun save(token: String) {
        synchronized(lock) {
            saveCalls++
            persisted = token
            _token.value = token
        }
    }

    override suspend fun clear() {
        synchronized(lock) {
            clearCalls++
            persisted = null
            _token.value = null
        }
    }

    override suspend fun clearIfCurrent(token: String): Boolean = synchronized(lock) {
        clearIfCurrentCalls++
        if (_token.value == token) {
            clearIfCurrentSuccesses++
            persisted = null
            _token.value = null
            true
        } else {
            false
        }
    }

    /** Zmiana tokenu „z zewnątrz” (np. z innego wątku w trakcie żądania), bez liczenia wywołań. */
    fun setFromOutside(token: String?) {
        synchronized(lock) {
            persisted = token
            _token.value = token
        }
    }
}
