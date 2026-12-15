package app.watify.ui.common

import app.watify.core.session.User
import app.watify.data.social.Comment
import app.watify.data.tracks.Visibility

// Limits of the API that the app checks before it sends anything. Lengths are in code points.

const val SEARCH_MAX_LENGTH = 200
const val PLAYLIST_TITLE_MAX = 100
const val PLAYLIST_MAX_TRACKS = 500
const val COMMENT_MAX = 2000
const val REPORT_DETAILS_MAX = 2000

const val PRIVATE_BADGE = "Private"
const val RETRY = "Try again"

/** Result of checking one form field. */
sealed interface FieldCheck<out T> {
    /** [value] without white space around it. */
    data class Ok<out T>(val value: T) : FieldCheck<T>
    data class Invalid(val message: String) : FieldCheck<Nothing>
}

fun String.codePointLength(): Int = codePointCount(0, length)

private fun checkText(raw: String, max: Int, empty: String, tooLong: String): FieldCheck<String> {
    val text = raw.trim()
    return when {
        text.isEmpty() -> FieldCheck.Invalid(empty)
        text.codePointLength() > max -> FieldCheck.Invalid(tooLong)
        else -> FieldCheck.Ok(text)
    }
}

/** An empty phrase is fine and means "no phrase". */
fun checkSearchQuery(raw: String): FieldCheck<String?> {
    val query = raw.trim()
    return when {
        query.isEmpty() -> FieldCheck.Ok(null)
        query.codePointLength() > SEARCH_MAX_LENGTH ->
            FieldCheck.Invalid("Use at most $SEARCH_MAX_LENGTH characters.")
        else -> FieldCheck.Ok(query)
    }
}

/** Y4. */
fun checkPlaylistTitle(raw: String): FieldCheck<String> =
    checkText(raw, PLAYLIST_TITLE_MAX, "Enter a title.", "A title has at most $PLAYLIST_TITLE_MAX characters.")

/** C1. */
fun checkComment(raw: String): FieldCheck<String> =
    checkText(raw, COMMENT_MAX, "Write something first.", "A comment has at most $COMMENT_MAX characters.")

/** C2. */
fun canEditComment(viewer: User?, comment: Comment): Boolean = viewer != null && viewer.id == comment.authorId

/** C2. */
fun canDeleteComment(viewer: User?, comment: Comment, trackOwnerId: String?): Boolean =
    viewer != null && (viewer.id == comment.authorId || viewer.id == trackOwnerId)

fun visibilityLabel(v: Visibility): String = when (v) {
    Visibility.Public -> "Public"
    Visibility.Private -> "Private"
}

/** "1 track", "5 tracks". */
fun countLabel(count: Int, one: String, many: String = one + "s"): String =
    if (count == 1) "1 $one" else "$count $many"

fun tracksLabel(count: Int): String = countLabel(count, "track")
