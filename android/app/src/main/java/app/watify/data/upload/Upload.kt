package app.watify.data.upload

import app.watify.core.ApiResult
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import java.io.InputStream

/** Źródło treści pliku; otwierane dopiero przy wysyłaniu (bez wczytywania całości do pamięci). */
fun interface UploadSource {
    fun open(): InputStream
}

/** Plik wybrany przez użytkownika. [sizeBytes] null, gdy system nie zna rozmiaru. */
data class PickedFile(
    val name: String,
    val sizeBytes: Long?,
    val mimeType: String?,
    val source: UploadSource,
)

interface UploadRepository {
    /** Pole formularza `visibility` wysyłane zawsze (RP31). */
    suspend fun upload(title: String, file: PickedFile, visibility: Visibility = Visibility.Public): ApiResult<Recording>
}
