package app.watify.ui.account

import app.watify.ui.common.codePointLength

data class PasswordRule(val label: String, val isMet: Boolean)

/** What the app checks before it asks the API, which checks everything again. */
object AuthValidation {
    const val PASSWORD_MIN = 8
    const val PASSWORD_MAX = 128
    const val DISPLAY_NAME_MAX = 50

    // White space written out: the (?U) flag works on the JVM but Android's regex (ICU) refuses it.
    private const val WHITE_SPACE =
        "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
    private val EMAIL = Regex("^[^$WHITE_SPACE@]+@[^$WHITE_SPACE@]+\\.[^$WHITE_SPACE@]+$")

    fun validateEmail(email: String): String? {
        val value = email.trim()
        return when {
            value.isEmpty() -> "Enter your email address."
            !EMAIL.matches(value) -> "This does not look like an email address."
            else -> null
        }
    }

    /** The rules for a new password, each with whether [password] meets it. */
    fun passwordRules(password: String): List<PasswordRule> = listOf(
        PasswordRule("At least $PASSWORD_MIN characters", password.codePointLength() >= PASSWORD_MIN),
        PasswordRule("A lowercase letter", password.any { it.isLowerCase() }),
        PasswordRule("An uppercase letter", password.any { it.isUpperCase() }),
        PasswordRule("A digit", password.any { it.isDigit() }),
        PasswordRule("A symbol (a space counts)", password.any { !it.isLetterOrDigit() }),
    )

    fun validateNewPassword(password: String): String? = when {
        password.codePointLength() > PASSWORD_MAX -> "A password has at most $PASSWORD_MAX characters."
        passwordRules(password).any { !it.isMet } -> "The password does not meet every rule below."
        else -> null
    }

    fun validateDisplayName(name: String): String? {
        val length = name.trim().codePointLength()
        return when {
            length == 0 -> "Enter a display name."
            length > DISPLAY_NAME_MAX -> "A display name has at most $DISPLAY_NAME_MAX characters."
            else -> null
        }
    }

    /** At login only its presence: the API decides about the rest. */
    fun validateLoginPassword(password: String): String? = if (password.isEmpty()) "Enter your password." else null
}
