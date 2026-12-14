package app.watify.ui.theme

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.settings.SettingsStore
import app.watify.core.settings.ThemeChoice
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The choice of the theme, in the scope of the activity. */
class ThemeViewModel(private val settings: SettingsStore) : ViewModel() {
    /** null before the stored choice is read; MainActivity draws nothing until then. */
    val theme: StateFlow<ThemeChoice?> = settings.theme

    init {
        viewModelScope.launch { settings.load() }
    }

    /** The store sets the choice in memory at once, then writes it. */
    fun select(choice: ThemeChoice) {
        viewModelScope.launch { settings.setTheme(choice) }
    }
}
