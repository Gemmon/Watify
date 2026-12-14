package app.watify.core.error

import app.watify.core.ApiFailure

/** Zamienia porażkę wywołania API na komunikat dla użytkownika (docs/mobile-spec.md, ER). */
interface ErrorTranslator {
    fun translate(failure: ApiFailure): String
}
