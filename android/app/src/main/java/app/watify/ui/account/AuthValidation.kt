package app.watify.ui.account

/** Walidacja formularzy kont (tabela „Walidacja po stronie klienta” w docs/mobile-spec.md). */
object AuthValidation {
    const val PASSWORD_MIN = 8
    const val PASSWORD_MAX = 128
    const val DISPLAY_NAME_MIN = 3
    const val DISPLAY_NAME_MAX = 30

    // Białe znaki jak `\s` w JS (web: frontend/src/auth/validation.ts), wypisane jawnie: flaga (?U)
    // działa na JVM, ale regex Androida (ICU) jej nie obsługuje — PatternSyntaxException przy starcie.
    private const val JS_WHITESPACE =
        "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
    private val EMAIL_REGEX = Regex("^[^$JS_WHITESPACE@]+@[^$JS_WHITESPACE@]+\\.[^$JS_WHITESPACE@]+$")

    fun validateEmail(email: String): String? {
        val value = email.trim()
        return when {
            value.isEmpty() -> "Podaj adres e-mail"
            !EMAIL_REGEX.matches(value) -> "To nie wygląda na poprawny adres e-mail"
            else -> null
        }
    }

    /** Hasło przy rejestracji (bez trim). */
    fun validateNewPassword(password: String): String? {
        val n = password.codePointLength()
        return when {
            n < PASSWORD_MIN -> "Hasło musi mieć co najmniej $PASSWORD_MIN znaków"
            n > PASSWORD_MAX -> "Hasło może mieć najwyżej $PASSWORD_MAX znaków"
            else -> null
        }
    }

    fun validateDisplayName(name: String): String? {
        val n = name.trim().codePointLength()
        return when {
            n < DISPLAY_NAME_MIN -> "Nazwa musi mieć co najmniej $DISPLAY_NAME_MIN znaki"
            n > DISPLAY_NAME_MAX -> "Nazwa może mieć najwyżej $DISPLAY_NAME_MAX znaków"
            else -> null
        }
    }

    /** Hasło przy logowaniu — tylko obecność; długość sprawdza backend (401). */
    fun validateLoginPassword(password: String): String? =
        if (password.isEmpty()) "Podaj hasło" else null

    // Długość w znakach Unicode (code points), jak w Pythonie po stronie backendu.
    private fun String.codePointLength(): Int = codePointCount(0, length)
}
