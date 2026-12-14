package app.watify.ui.upload

import app.watify.ui.common.formatSize

/** Walidacja uploadu zgodna z ALLOWED_FORMATS i MAX_UPLOAD_MB backendu (docs/mobile-spec.md). */
object UploadValidation {
    val ALLOWED_EXTENSIONS = listOf(".mp3", ".wav", ".ogg", ".m4a", ".aac", ".flac")
    const val MAX_UPLOAD_MB = 100
    const val MAX_UPLOAD_BYTES = MAX_UPLOAD_MB * 1024L * 1024L
    const val TITLE_MAX = 200

    const val FILE_REQUIRED = "Wybierz plik"
    const val TITLE_REQUIRED = "Podaj tytuł"
    val FORMAT_ERROR = "Nieobsługiwany format. Dozwolone: ${ALLOWED_EXTENSIONS.joinToString(", ")}"
    const val TITLE_TOO_LONG = "Tytuł może mieć najwyżej $TITLE_MAX znaków"

    /** Rozszerzenie od ostatniej kropki (małe litery); "" gdy brak kropki. */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot >= 0) name.substring(dot).lowercase() else ""
    }

    fun validateFile(name: String, sizeBytes: Long?): String? = when {
        extensionOf(name) !in ALLOWED_EXTENSIONS -> FORMAT_ERROR
        sizeBytes != null && sizeBytes > MAX_UPLOAD_BYTES ->
            "Plik ma ${formatSize(sizeBytes)} — limit to $MAX_UPLOAD_MB MB"
        else -> null
    }

    fun validateTitle(title: String): String? {
        val trimmed = title.trim()
        return when {
            trimmed.isEmpty() -> TITLE_REQUIRED
            trimmed.codePointCount(0, trimmed.length) > TITLE_MAX -> TITLE_TOO_LONG
            else -> null
        }
    }

    /**
     * Tytuł podpowiadany z nazwy pliku: bez ostatniego rozszerzenia (jak web: `/\.[^.]+$/`),
     * najwyżej [TITLE_MAX] code points.
     */
    fun titleFromFileName(name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot >= 0 && dot < name.length - 1) name.substring(0, dot) else name
        return limitCodePoints(base, TITLE_MAX)
    }

    /** Przycina tekst do [max] code points (bez rozcinania par zastępczych). */
    fun limitCodePoints(s: String, max: Int): String =
        if (s.codePointCount(0, s.length) <= max) s else s.substring(0, s.offsetByCodePoints(0, max))
}
