package app.watify.core.error

import app.watify.core.ApiFailure

/** Turns a failed API call into a message for the user: rules N in docs/mobile/android-contract.md. */
interface ErrorTranslator {
    fun translate(failure: ApiFailure): String
}
