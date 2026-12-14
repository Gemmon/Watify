package app.watify.data.upload

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.Network
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Headers.Companion.toHeaders
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.source

/** [client] must be the storage client: a token or another extra header breaks the signature (U4). */
class OkHttpStoragePut(private val client: OkHttpClient) : StoragePut {
    override suspend fun put(
        target: PresignedPut,
        content: UploadContent,
        onSent: (bytes: Long) -> Unit,
    ): ApiResult<Unit> {
        val request = Request.Builder()
            .url(target.url)
            .headers(target.headers.toHeaders())
            .put(Body(target.headers.contentType() ?: content.contentType, content, onSent))
            .build()
        return try {
            runInterruptible(Dispatchers.IO) {
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        ApiResult.Success(Unit)
                    } else {
                        ApiResult.Failure(ApiFailure.Http(response.code, null))
                    }
                }
            }
        } catch (e: UnreadableContentException) {
            ApiResult.Failure(ApiFailure.Unexpected(e.message))
        } catch (_: IOException) {
            ApiResult.Failure(ApiFailure.Network)
        }
    }

    private fun Map<String, String>.contentType(): String? =
        entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.value

    private class Body(
        private val type: String,
        private val content: UploadContent,
        private val onSent: (Long) -> Unit,
    ) : RequestBody() {
        override fun contentType(): MediaType? = type.toMediaTypeOrNull()
        override fun contentLength(): Long = content.length

        override fun writeTo(sink: BufferedSink) {
            val source = try {
                content.source.open().source()
            } catch (e: IOException) {
                throw UnreadableContentException(e)
            } catch (e: SecurityException) {
                throw UnreadableContentException(e)
            }
            source.use {
                val buffer = Buffer()
                var sent = 0L
                while (true) {
                    val read = it.read(buffer, CHUNK)
                    if (read == -1L) break
                    sink.write(buffer, read)
                    sent += read
                    onSent(sent)
                }
            }
        }
    }

    private companion object {
        const val CHUNK = 64L * 1024
    }
}

/** The picked file is gone or may not be read any more: trying again would not help. */
class UnreadableContentException(cause: Throwable) : IOException("The file cannot be read any more.", cause)
