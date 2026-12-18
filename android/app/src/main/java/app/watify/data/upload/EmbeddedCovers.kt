package app.watify.data.upload

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Looks for the cover inside an audio file (D-093); null when there is none that can be sent. */
fun interface CoverFinder {
    suspend fun find(audio: PickedFile): PickedFile?
}

/**
 * Keeps a found cover as a file of its own in [directory], so an upload that waits can still send
 * it after a restart. Covers that no upload in [store] needs go when the next one is looked for.
 */
class EmbeddedCovers(
    private val directory: File,
    private val store: UploadJobStore,
    /** The front cover in the tags of the file, as it is stored there. */
    private val read: (uri: String) -> ByteArray?,
    /** The media type of a picture; null when it cannot be drawn. */
    private val typeOf: (ByteArray) -> String?,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CoverFinder {
    override suspend fun find(audio: PickedFile): PickedFile? = withContext(dispatcher) {
        val needed = store.jobs.first().mapNotNull { it.form.cover?.uri }.toSet()
        directory.listFiles()?.filter { it.address !in needed }?.forEach { it.delete() }
        val picture = read(audio.uri)?.takeIf { it.size <= MAX_COVER_BYTES } ?: return@withContext null
        val type = typeOf(picture)?.takeIf { it in COVER_TYPES } ?: return@withContext null
        val file = File(directory, "${UUID.randomUUID()}.${type.substringAfter('/')}")
        try {
            directory.mkdirs()
            file.writeBytes(picture)
        } catch (_: IOException) {
            file.delete()
            return@withContext null
        }
        PickedFile(file.address, file.name, picture.size.toLong(), type)
    }

    /** Paths here are the app's own and need no escaping. */
    private val File.address get() = "file://$absolutePath"

    companion object {
        /** The limits of a cover, picked or found (U2). */
        const val MAX_COVER_BYTES = 10L * 1024 * 1024
        val COVER_TYPES = listOf("image/jpeg", "image/png", "image/webp")

        fun create(context: Context, store: UploadJobStore) = EmbeddedCovers(
            // Not in a backup: the uploads it belongs to are not there either.
            directory = File(context.noBackupFilesDir, "covers"),
            store = store,
            read = { uri -> embeddedPicture(context, uri) },
            typeOf = ::drawableType,
        )

        private fun embeddedPicture(context: Context, uri: String): ByteArray? {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(context, uri.toUri())
                retriever.embeddedPicture
            } catch (_: RuntimeException) {
                // Not a file the platform can read, or no right to read it: there is no cover to show.
                null
            } finally {
                retriever.release()
            }
        }

        /** Decodes a small version: a damaged picture would be dropped by the server without a word. */
        private fun drawableType(picture: ByteArray): String? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(picture, 0, picture.size, options)
            val type = options.outMimeType ?: return null
            options.inJustDecodeBounds = false
            options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / 256).coerceAtLeast(1)
            val bitmap = BitmapFactory.decodeByteArray(picture, 0, picture.size, options) ?: return null
            bitmap.recycle()
            return type
        }
    }
}
