package app.watify

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.watify.ui.navigation.WatifyNavHost
import app.watify.ui.theme.ThemeViewModel
import app.watify.ui.theme.WatifyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as WatifyApp).container
        setContent {
            // Wybór motywu w zakresie aktywności; szuflada (WatifyNavHost) go zmienia.
            val themeViewModel: ThemeViewModel = viewModel(
                factory = viewModelFactory { initializer { ThemeViewModel(container.settingsStore) } },
            )
            val theme by themeViewModel.theme.collectAsStateWithLifecycle()
            // Do wczytania wyboru (milisekundy) nic nie rysujemy — bez mignięcia złego motywu.
            theme?.let { choice ->
                WatifyTheme(choice) {
                    WatifyNavHost(container, themeViewModel)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // SV5: połączenie z serwisem odtwarzacza — mini-odtwarzacz od razu widzi przywrócony stan.
        (application as WatifyApp).container.musicPlayer.connect()
    }

    override fun onStop() {
        super.onStop()
        // Przy obrocie połączenie zostaje; poza tym serwis żyje sam tylko wtedy, gdy gra.
        if (!isChangingConfigurations) (application as WatifyApp).container.musicPlayer.disconnect()
    }
}
