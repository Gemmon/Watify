package app.watify.ui.upload

import androidx.compose.foundation.layout.size
import app.watify.R
import app.watify.core.error.TextResource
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

    fun validateAudio(file: PickedFile?): TextResource? = when {
        file == null -> TextResource(R.string.upload_validation_choose_an_audio_file)
        file.mimeType?.let { it.startsWith("audio/") || it in OTHER_AUDIO_TYPES } != true ->
            TextResource(R.string.upload_validation_choose_an_audio_file_mp3_wav_flac)
        file.sizeBytes == 0L -> TextResource(R.string.upload_validation_that_file_is_empty)
        file.sizeBytes != null && file.sizeBytes > MAX_AUDIO_BYTES ->
            TextResource(R.string.upload_validation_audio_too_large, formatSize(file.sizeBytes))
        else -> null
    }

    fun validateCover(file: PickedFile?): TextResource? = when {
        file == null -> null
        file.mimeType !in COVER_TYPES -> TextResource(R.string.upload_validation_the_cover_must_be_a_jpeg_png)
        file.sizeBytes != null && file.sizeBytes > MAX_COVER_BYTES -> TextResource(R.string.upload_validation_the_cover_must_be_10_mb_or)
        else -> null
    }

    fun validateTitle(title: String): TextResource? = when {
        title.isBlank() -> TextResource(R.string.validation_enter_a_title)
        title.trim().codePointLength() > TITLE_MAX -> TextResource(R.string.validation_title_too_long, TITLE_MAX)
        else -> null
    }

    fun validateDescription(text: String): TextResource? =
        TextResource(R.string.upload_validation_description_too_long, DESCRIPTION_MAX).takeIf { text.trim().codePointLength() > DESCRIPTION_MAX }

    /** Tags are typed in one field with commas between them; the same tag twice counts once. */
    fun parseTags(text: String): List<String> =
        text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    fun validateTags(text: String): TextResource? {
        val tags = parseTags(text)
        return when {
            tags.size > TAGS_MAX -> TextResource(R.string.upload_validation_use_at_most_tags_max_tags, TAGS_MAX)
            tags.any { it.codePointLength() > TAG_MAX } -> TextResource(R.string.upload_validation_a_tag_has_at_most_tag_max, TAG_MAX)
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
