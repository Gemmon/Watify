package app.watify.data.upload

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import okio.source

/** Files picked with the system picker: their name, size and type, and later their bytes. */
class ContentResolverFiles(private val resolver: ContentResolver) : UploadFiles {
    /** null when the file cannot be read. */
    fun describe(uri: Uri): PickedFile? {
        val (name, size) = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (!cursor.moveToFirst()) return null
                    val nameAt = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeAt = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val name = if (nameAt >= 0 && !cursor.isNull(nameAt)) cursor.getString(nameAt) else null
                    val size = if (sizeAt >= 0 && !cursor.isNull(sizeAt)) cursor.getLong(sizeAt) else null
                    name to size?.takeIf { it >= 0 }
                } ?: return null
        } catch (_: SecurityException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        return PickedFile(
            uri = uri.toString(),
            name = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: return null,
            sizeBytes = size ?: measure(uri),
            mimeType = resolver.getType(uri),
        )
    }

    /** Keeps the right to read the file after a restart, so a waiting upload can still be sent. */
    fun keepAccess(uri: Uri) {
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // This provider does not offer it; the upload works while the process lives.
        }
    }

    override fun open(file: PickedFile): UploadContent? {
        val uri = Uri.parse(file.uri)
        val length = measure(uri) ?: file.sizeBytes ?: return null
        return UploadContent(
            contentType = file.mimeType ?: return null,
            length = length,
            source = { resolver.openInputStream(uri) ?: throw FileNotFoundException(file.name) },
        )
    }

    private fun measure(uri: Uri): Long? = try {
        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { length -> length >= 0 } }
    } catch (_: FileNotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
