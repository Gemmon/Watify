package app.watify.core.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.ConfigurationCompat
import androidx.core.os.LocaleListCompat
import app.watify.R

enum class AppLanguage(val tag: String, @StringRes val nameRes: Int) {
    English("en", R.string.language_en),
    Polish("pl", R.string.language_pl),
    French("fr", R.string.language_fr),
    German("de", R.string.language_de),
    Spanish("es", R.string.language_es),
}

fun currentLanguage(context: Context): AppLanguage {
    val locales = ConfigurationCompat.getLocales(ContextCompat.getContextForLanguage(context).resources.configuration)
    for (index in 0 until locales.size()) {
        AppLanguage.entries.firstOrNull { it.tag == locales[index]?.language }?.let { return it }
    }
    return AppLanguage.English
}

fun applyLanguage(tag: String) {
    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
}
