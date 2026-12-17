package app.watify.ui.account

import app.watify.R
import app.watify.core.error.TextResource
import app.watify.ui.common.codePointLength

data class PasswordRule(val label: TextResource, val isMet: Boolean)

/** What the app checks before it asks the API, which checks everything again. */
object AuthValidation {
    const val PASSWORD_MIN = 8
    const val PASSWORD_MAX = 128
    const val DISPLAY_NAME_MAX = 50

    // White space written out: the (?U) flag works on the JVM but Android's regex (ICU) refuses it.
    private const val WHITE_SPACE =
        "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
    private val EMAIL = Regex("^[^$WHITE_SPACE@]+@[^$WHITE_SPACE@]+\\.[^$WHITE_SPACE@]+$")

    fun validateEmail(email: String): TextResource? {
        val value = email.trim()
        return when {
            value.isEmpty() -> TextResource(R.string.account_validation_enter_your_email_address)
            !EMAIL.matches(value) -> TextResource(R.string.account_validation_this_does_not_look_like_an_email)
            else -> null
        }
    }

    /** The rules for a new password, each with whether [password] meets it. */
    fun passwordRules(password: String): List<PasswordRule> = listOf(
        PasswordRule(TextResource(R.string.account_password_min_length, PASSWORD_MIN), password.codePointLength() >= PASSWORD_MIN),
        PasswordRule(TextResource(R.string.account_validation_a_lowercase_letter), password.any { it.isLowerCase() }),
        PasswordRule(TextResource(R.string.account_validation_an_uppercase_letter), password.any { it.isUpperCase() }),
        PasswordRule(TextResource(R.string.account_validation_a_digit), password.any { it.isDigit() }),
        PasswordRule(TextResource(R.string.account_validation_a_symbol_a_space_counts), password.any { !it.isLetterOrDigit() }),
    )

    fun validateNewPassword(password: String): TextResource? = when {
        password.codePointLength() > PASSWORD_MAX -> TextResource(R.string.account_validation_password_too_long, PASSWORD_MAX)
        passwordRules(password).any { !it.isMet } -> TextResource(R.string.account_validation_the_password_does_not_meet_every_rule)
        else -> null
    }

    fun validateDisplayName(name: String): TextResource? {
        val length = name.trim().codePointLength()
        return when {
            length == 0 -> TextResource(R.string.account_validation_enter_a_display_name)
            length > DISPLAY_NAME_MAX -> TextResource(R.string.account_validation_display_name_too_long, DISPLAY_NAME_MAX)
            else -> null
        }
    }

    /** At login only its presence: the API decides about the rest. */
    fun validateLoginPassword(password: String): TextResource? = if (password.isEmpty()) TextResource(R.string.account_validation_enter_your_password) else null
}
