package app.watify.ui.theme

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.settings.SettingsStore
import app.watify.core.settings.ThemeChoice
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Wybór motywu (zakres aktywności) — TV w docs/mobile-spec.md. */
class ThemeViewModel(private val settings: SettingsStore) : ViewModel() {
    /** null — przed wczytaniem zapisanego wyboru (MainActivity nie rysuje wtedy treści). TV1, TV3: lustro magazynu. */
    val theme: StateFlow<ThemeChoice?> = settings.theme

    init {
        viewModelScope.launch { settings.load() } // TV1
    }

    /** TV2: magazyn ustawia wybór w pamięci od razu, potem zapisuje. */
    fun select(choice: ThemeChoice) {
        viewModelScope.launch { settings.setTheme(choice) }
    }
}
