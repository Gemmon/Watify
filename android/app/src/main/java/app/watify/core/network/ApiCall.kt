package app.watify.core.network

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException

/** Wykonuje wywołanie Retrofit i zamienia wynik na [ApiResult] (nie rzuca poza [CancellationException]). */
suspend fun <T> apiCall(block: suspend () -> Response<T>): ApiResult<T> {
    val response = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        return ApiResult.Failure(ApiFailure.Network)
    } catch (e: Exception) {
        // Np. SerializationException przy niepoprawnym JSON w odpowiedzi 2xx.
        return ApiResult.Failure(ApiFailure.Unexpected(e.message))
    }
    if (!response.isSuccessful) {
        val body = try {
            response.errorBody()?.string()
        } catch (_: IOException) {
            null
        }
        return ApiResult.Failure(ApiFailure.Http(response.code(), body?.ifEmpty { null }))
    }
    val body = response.body()
    @Suppress("UNCHECKED_CAST")
    return when {
        body != null -> ApiResult.Success(body)
        // 204 / pusta treść dla Response<Unit>.
        else -> ApiResult.Success(Unit as T)
    }
}
