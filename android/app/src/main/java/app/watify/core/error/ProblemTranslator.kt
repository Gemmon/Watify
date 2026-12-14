package app.watify.core.error

import app.watify.core.ApiFailure
import app.watify.core.network.Network
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The last segment of the problem `type` (`terms-not-accepted`), or null without a known one. */
fun ApiFailure.problemType(): String? =
    (this as? ApiFailure.Http)?.body?.let(::parseProblem)?.text("type")
        ?.takeIf { it.startsWith(PROBLEM_TYPE_BASE) }?.removePrefix(PROBLEM_TYPE_BASE)

private const val PROBLEM_TYPE_BASE = "https://watify.app/problems/"

private fun parseProblem(body: String): JsonObject? = try {
    Json.parseToJsonElement(body) as? JsonObject
} catch (_: IllegalArgumentException) {
    null
}

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.ifBlank { null }

/** Sentences for API failures: rules N in docs/mobile/android-contract.md. Never throws. */
class ProblemTranslator : ErrorTranslator {
    override fun translate(failure: ApiFailure): String = when (failure) {
        is ApiFailure.Http -> http(failure)
        ApiFailure.Network -> NETWORK
        is ApiFailure.Unexpected -> GENERIC
    }

    private fun http(failure: ApiFailure.Http): String {
        failure.problemType()?.let { type -> BY_TYPE[type]?.let { return it } }
        if (failure.status == 429) return TOO_MANY
        if (failure.status !in 400..499) return GENERIC
        val problem = failure.body?.let(::parseProblem)
        if (failure.status == 422) validation(problem)?.let { return it }
        return problem?.text("detail") ?: GENERIC
    }

    private fun validation(problem: JsonObject?): String? =
        (problem?.get("errors") as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.text("msg") }
            ?.distinct()
            ?.joinToString("\n")
            ?.ifEmpty { null }

    companion object {
        const val NETWORK = "Could not reach Watify. Check your connection and try again."
        const val GENERIC = "Something went wrong. Try again in a moment."
        const val TOO_MANY = "Too many attempts. Wait a moment and try again."

        val BY_TYPE: Map<String, String> = mapOf(
            "email-not-verified" to "Confirm your email first. Open the link we sent you, then log in.",
            "account-banned" to "This account is blocked.",
            "invalid-token" to "This link does not work any more. Ask for a new one.",
            "wrong-password" to "The password is not correct.",
            "password-required" to "Set a password first with “Forgot password”.",
            "terms-not-accepted" to "Accept the terms of use first.",
            "terms-outdated" to "The terms have changed. Read and accept the new version.",
            "upload-banned" to "Uploading is switched off for this account.",
            "upload-quota-exceeded" to "You have reached the daily upload limit. Try again tomorrow.",
            "upload-not-found" to "The file has not arrived yet. Try the upload again.",
            "upload-url-expired" to "The upload took too long. Start it again.",
            "upload-too-large" to "The file is over the 200 MB limit.",
            "upload-not-audio" to "This file is not audio Watify can read.",
            "illegal-transition" to "The track cannot be changed this way right now.",
            "stream-not-ready" to "The track is still being processed.",
        )
    }
}
