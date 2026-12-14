package app.watify.core.network

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import java.io.IOException
import kotlinx.coroutines.CancellationException
import retrofit2.Response

/** Makes a Retrofit call and returns it as an [ApiResult]; throws nothing but [CancellationException]. */
suspend fun <T> apiCall(block: suspend () -> Response<T>): ApiResult<T> {
    val response = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        return ApiResult.Failure(ApiFailure.Network)
    } catch (e: Exception) {
        // For example a SerializationException for broken JSON in a 2xx answer.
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
        // 204 or an empty body for Response<Unit>.
        else -> ApiResult.Success(Unit as T)
    }
}
