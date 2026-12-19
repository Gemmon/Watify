package app.watify.core.error

import app.watify.R
import app.watify.core.ApiFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The last segment of the problem `type` (`terms-not-accepted`), or null without a known one. */
fun ApiFailure.problemType(): String? =
    (this as? ApiFailure.Http)?.body?.let(::parseProblem)?.text("type")
        ?.substringAfterLast('/')

private fun parseProblem(body: String): JsonObject? = try {
    Json.parseToJsonElement(body) as? JsonObject
} catch (_: IllegalArgumentException) {
    null
}

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.ifBlank { null }

/** Sentences for API failures: rules N in docs/mobile/android-contract.md. Never throws. */
class ProblemTranslator(private val lookup: (Int, Array<out Any>) -> String) : ErrorTranslator {
    override fun string(id: Int, vararg arguments: Any): String = lookup(id, arguments)

    override fun translate(failure: ApiFailure): String = when (failure) {
        is ApiFailure.Http -> http(failure)
        ApiFailure.Network -> string(R.string.errors_network)
        is ApiFailure.Unexpected -> string(R.string.errors_generic)
    }

    private fun http(failure: ApiFailure.Http): String {
        val problem = failure.body?.let(::parseProblem)
        problem?.text("type")?.substringAfterLast('/')?.let { slug ->
            BY_TYPE[slug]?.let { return string(it) }
        }
        if (failure.status == 429) return string(R.string.errors_rate_limit)
        return validation(problem) ?: problem?.text("detail") ?: problem?.text("title") ?: string(R.string.errors_generic)
    }

    private fun validation(problem: JsonObject?): String? =
        (problem?.get("errors") as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.text("msg") }
            ?.distinct()
            ?.joinToString(" ")
            ?.ifEmpty { null }

    companion object {
        val BY_TYPE: Map<String, Int> = mapOf(
            "account-banned" to R.string.errors_account_banned,
            "email-not-verified" to R.string.errors_email_not_verified,
            "google-email-not-authoritative" to R.string.errors_google_email_not_authoritative,
            "illegal-transition" to R.string.errors_illegal_transition,
            "invalid-token" to R.string.errors_invalid_token,
            "password-required" to R.string.errors_password_required,
            "stream-not-ready" to R.string.errors_stream_not_ready,
            "terms-not-accepted" to R.string.errors_terms_not_accepted,
            "terms-outdated" to R.string.errors_terms_outdated,
            "upload-banned" to R.string.errors_upload_banned,
            "upload-details-pending" to R.string.errors_upload_details_pending,
            "upload-draft-expired" to R.string.errors_upload_draft_expired,
            "upload-not-audio" to R.string.errors_upload_not_audio,
            "upload-not-found" to R.string.errors_upload_not_found,
            "upload-not-in-parts" to R.string.errors_upload_not_in_parts,
            "upload-quota-exceeded" to R.string.errors_upload_quota_exceeded,
            "upload-too-large" to R.string.errors_upload_too_large,
            "upload-url-expired" to R.string.errors_upload_url_expired,
            "wrong-password" to R.string.errors_wrong_password,
        )
    }
}
