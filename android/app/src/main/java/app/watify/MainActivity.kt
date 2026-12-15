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
            // In the scope of the activity: the drawer changes it.
            val themeViewModel: ThemeViewModel = viewModel(
                factory = viewModelFactory { initializer { ThemeViewModel(container.settingsStore) } },
            )
            val theme by themeViewModel.theme.collectAsStateWithLifecycle()
            // Nothing is drawn until the choice is read (milliseconds), so the wrong theme never flashes.
            theme?.let { choice ->
                WatifyTheme(choice) {
                    WatifyNavHost(container, themeViewModel)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // The player bar shows the restored state at once.
        (application as WatifyApp).container.musicPlayer.connect()
    }

    override fun onStop() {
        super.onStop()
        // A rotation keeps the connection; without it the service lives on only while it plays.
        if (!isChangingConfigurations) (application as WatifyApp).container.musicPlayer.disconnect()
    }
}
