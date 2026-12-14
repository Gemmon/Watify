package app.watify.core

/** Why an API call failed. [app.watify.core.error.ErrorTranslator] turns it into text. */
sealed interface ApiFailure {
    /** An HTTP answer other than 2xx; [body] is its raw text, null when empty. */
    data class Http(val status: Int, val body: String?) : ApiFailure

    /** No connection, a timeout or a connection that broke (IOException). */
    data object Network : ApiFailure

    /** Anything else, for example broken JSON in a 2xx answer. */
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
