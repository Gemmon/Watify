package app.watify.data.upload

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileNotFoundException

/** Opis pliku wybranego systemowym selektorem (nazwa, rozmiar, typ) + strumień z ContentResolver. */
class ContentResolverFiles(private val resolver: ContentResolver) {
    /** `null`, gdy nie da się odczytać metadanych (brak wiersza, brak uprawnień). */
    fun describe(uri: Uri): PickedFile? {
        val (name, size) = try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                // Dostawca może nie znać rozmiaru (kolumna pusta) — wtedy null.
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else null
                name to size?.takeIf { it >= 0 }
            } ?: return null
        } catch (_: SecurityException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val displayName = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: return null
        return PickedFile(
            name = displayName,
            sizeBytes = size,
            mimeType = resolver.getType(uri),
            source = UploadSource {
                resolver.openInputStream(uri) ?: throw FileNotFoundException("Nie można otworzyć $uri")
            },
        )
    }
}
