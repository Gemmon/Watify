package app.watify.data

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import java.util.UUID

/** What the API would answer for an id that cannot exist. */
internal val NOT_FOUND: ApiResult.Failure = ApiResult.Failure(ApiFailure.Http(404, null))

// UUID.fromString is too lenient (it takes "1-1-1-1-1"), hence the strict pattern.
private val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

internal fun parseUuid(id: String): UUID? = if (UUID_PATTERN.matches(id)) UUID.fromString(id) else null

/** Runs [block] with the parsed id; a malformed one is simply not found. */
internal inline fun <T> withUuid(id: String, block: (UUID) -> ApiResult<T>): ApiResult<T> =
    parseUuid(id)?.let(block) ?: NOT_FOUND
