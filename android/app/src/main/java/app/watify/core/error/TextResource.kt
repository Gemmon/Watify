package app.watify.core.error

import androidx.annotation.StringRes

data class TextResource(@StringRes val id: Int, val arguments: List<Any> = emptyList()) {
    constructor(@StringRes id: Int, vararg arguments: Any) : this(id, arguments.toList())

    fun resolve(translator: ErrorTranslator): String = translator.string(id, *arguments.toTypedArray())
}
