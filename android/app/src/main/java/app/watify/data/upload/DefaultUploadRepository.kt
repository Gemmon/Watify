package app.watify.data.upload

import app.watify.api.apis.RecordingsApi
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import app.watify.data.recordings.toDomain
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source

/** Multipart strumieniowany z [UploadSource] — RP5–RP8, RP31 w docs/mobile-spec.md. */
class DefaultUploadRepository(private val api: RecordingsApi) : UploadRepository {
    override suspend fun upload(title: String, file: PickedFile, visibility: Visibility): ApiResult<Recording> {
        val part = MultipartBody.Part.createFormData("file", file.name, StreamingFileBody(file))
        // `title` i `visibility` (String) przechodzą przez ScalarsConverterFactory (pierwszy w ApiClient)
        // — zwykły tekst, bez cudzysłowów JSON. `visibility` wysyłane zawsze (RP31).
        return apiCall { api.uploadRecordingRecordingsPost(title, part, visibility.apiValue()) }.map { it.toDomain() }
    }
}

private fun Visibility.apiValue(): String = when (this) {
    Visibility.Public -> "public"
    Visibility.Unlisted -> "unlisted"
}

/**
 * Treść pliku czytana ze strumienia dopiero w [writeTo] — bez wczytywania całości do pamięci.
 * Każde wywołanie [writeTo] (np. ponowienie przez OkHttp) otwiera strumień od nowa.
 */
private class StreamingFileBody(private val file: PickedFile) : RequestBody() {
    private val type: MediaType = file.mimeType?.toMediaTypeOrNull() ?: OCTET_STREAM

    override fun contentType(): MediaType = type

    // -1 = długość nieznana (multipart pójdzie jako chunked).
    override fun contentLength(): Long = file.sizeBytes ?: -1L

    override fun writeTo(sink: BufferedSink) {
        file.source.open().source().use { sink.writeAll(it) }
    }

    private companion object {
        val OCTET_STREAM = "application/octet-stream".toMediaType()
    }
}
