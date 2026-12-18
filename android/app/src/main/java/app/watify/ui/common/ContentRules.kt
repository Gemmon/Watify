package app.watify.ui.common

import app.watify.R
import app.watify.core.error.TextResource
import app.watify.core.session.User
import app.watify.data.social.Comment

// Limits of the API that the app checks before it sends anything. Lengths are in code points.

const val SEARCH_MAX_LENGTH = 200
const val PLAYLIST_TITLE_MAX = 100
const val PLAYLIST_MAX_TRACKS = 500
const val COMMENT_MAX = 2000
const val REPORT_DETAILS_MAX = 2000

/** Result of checking one form field. */
sealed interface FieldCheck<out T> {
    /** [value] without white space around it. */
    data class Ok<out T>(val value: T) : FieldCheck<T>
    data class Invalid(val message: TextResource) : FieldCheck<Nothing>
}

fun String.codePointLength(): Int = codePointCount(0, length)

private fun checkText(raw: String, max: Int, empty: TextResource, tooLong: TextResource): FieldCheck<String> {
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
            FieldCheck.Invalid(TextResource(R.string.search_validation_query_too_long, SEARCH_MAX_LENGTH))
        else -> FieldCheck.Ok(query)
    }
}

/** Y4. */
fun checkPlaylistTitle(raw: String): FieldCheck<String> =
    checkText(raw, PLAYLIST_TITLE_MAX, TextResource(R.string.validation_enter_a_title), TextResource(R.string.validation_title_too_long, PLAYLIST_TITLE_MAX))

/** C1. */
fun checkComment(raw: String): FieldCheck<String> =
    checkText(raw, COMMENT_MAX, TextResource(R.string.validation_write_something_first), TextResource(R.string.comments_validation_comment_too_long, COMMENT_MAX))

/** C2, C8. */
fun canEditComment(viewer: User?, comment: Comment): Boolean =
    viewer != null && viewer.id == comment.authorId && !comment.isRemoved

/** C2. */
fun canDeleteComment(viewer: User?, comment: Comment, trackOwnerId: String?): Boolean =
    viewer != null && (viewer.id == comment.authorId || viewer.id == trackOwnerId)
