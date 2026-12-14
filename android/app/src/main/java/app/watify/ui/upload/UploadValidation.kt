package app.watify.ui.upload

import androidx.compose.foundation.layout.size
import app.watify.data.upload.PickedFile
import app.watify.ui.common.codePointLength
import app.watify.ui.common.formatSize
import kotlinx.coroutines.flow.filter

/** U1 and U2: what the app checks before it sends anything. */
object UploadValidation {
    const val TITLE_MAX = 200
    const val DESCRIPTION_MAX = 5000
    const val TAGS_MAX = 10
    const val TAG_MAX = 40
    const val MAX_AUDIO_BYTES = 200L * 1024 * 1024
    const val MAX_COVER_BYTES = 10L * 1024 * 1024
    val COVER_TYPES = listOf("image/jpeg", "image/png", "image/webp")
    val OTHER_AUDIO_TYPES = listOf("application/ogg", "video/mp4", "video/webm")

    fun validateAudio(file: PickedFile?): String? = when {
        file == null -> "Choose an audio file."
        file.mimeType?.let { it.startsWith("audio/") || it in OTHER_AUDIO_TYPES } != true ->
            "Choose an audio file (MP3, WAV, FLAC, AAC, OGG and so on)."
        file.sizeBytes == 0L -> "That file is empty."
        file.sizeBytes != null && file.sizeBytes > MAX_AUDIO_BYTES ->
            "That file is ${formatSize(file.sizeBytes)}; the limit is 200 MB."
        else -> null
    }

    fun validateCover(file: PickedFile?): String? = when {
        file == null -> null
        file.mimeType !in COVER_TYPES -> "The cover must be a JPEG, PNG or WebP image."
        file.sizeBytes != null && file.sizeBytes > MAX_COVER_BYTES -> "The cover must be 10 MB or smaller."
        else -> null
    }

    fun validateTitle(title: String): String? = when {
        title.isBlank() -> "Enter a title."
        title.trim().codePointLength() > TITLE_MAX -> "A title has at most $TITLE_MAX characters."
        else -> null
    }

    fun validateDescription(text: String): String? =
        "A description has at most $DESCRIPTION_MAX characters.".takeIf { text.trim().codePointLength() > DESCRIPTION_MAX }

    /** Tags are typed in one field with commas between them; the same tag twice counts once. */
    fun parseTags(text: String): List<String> =
        text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    fun validateTags(text: String): String? {
        val tags = parseTags(text)
        return when {
            tags.size > TAGS_MAX -> "Use at most $TAGS_MAX tags."
            tags.any { it.codePointLength() > TAG_MAX } -> "A tag has at most $TAG_MAX characters."
            else -> null
        }
    }

    /** The file name without its extension. */
    fun titleFromFileName(name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        return if (base.codePointLength() <= TITLE_MAX) base else base.substring(0, base.offsetByCodePoints(0, TITLE_MAX))
    }
}
