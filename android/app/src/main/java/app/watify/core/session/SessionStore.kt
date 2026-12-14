package app.watify.core.session

import kotlinx.coroutines.flow.StateFlow

/** Trwały magazyn tokenu sesji. */
interface SessionStore {
    /** Bieżący token w pamięci; null = brak. Przed [load] zawsze null. */
    val token: StateFlow<String?>

    /** Wczytuje zapisany token z trwałego magazynu do [token] i go zwraca. Idempotentne. */
    suspend fun load(): String?

    suspend fun save(token: String)

    suspend fun clear()

    /** Atomowo czyści token tylko, gdy bieżący == [token]. Zwraca true, gdy wyczyszczono. */
    suspend fun clearIfCurrent(token: String): Boolean
}

/** Szyfrowanie tokenu przed zapisem. */
interface TokenCipher {
    fun encrypt(plain: String): String

    /** null, gdy nie da się odszyfrować (np. utracony klucz). */
    fun decrypt(encoded: String): String?
}
