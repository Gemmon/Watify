package app.watify.core

/** Powód nieudanego wywołania API. Tłumaczenie na tekst: [app.watify.core.error.ErrorTranslator]. */
sealed interface ApiFailure {
    /** Odpowiedź HTTP spoza 2xx. [body] — surowa treść odpowiedzi (null, gdy pusta). */
    data class Http(val status: Int, val body: String?) : ApiFailure

    /** Brak połączenia, timeout, zerwane połączenie (IOException). */
    data object Network : ApiFailure

    /** Każdy inny błąd, np. niepoprawny JSON w odpowiedzi 2xx. */
    data class Unexpected(val message: String? = null) : ApiFailure
}

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data class Failure(val failure: ApiFailure) : ApiResult<Nothing>
}

inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(value))
    is ApiResult.Failure -> this
}
