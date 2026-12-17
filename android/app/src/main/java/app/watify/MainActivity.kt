package app.watify

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.watify.ui.navigation.WatifyNavHost
import app.watify.ui.navigation.playlistIdFromLink
import kotlinx.coroutines.flow.MutableStateFlow
import app.watify.ui.theme.ThemeViewModel
import app.watify.ui.theme.WatifyTheme

class MainActivity : ComponentActivity() {
    /** A shared playlist link the app was opened with, until the navigation takes it (D-087). */
    private val openPlaylist = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // After a rotation or a restore the link was already followed.
        if (savedInstanceState == null) takeLink(intent)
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
                    Box(Modifier.noFocusOnWindowReturn()) {
                        WatifyNavHost(container, themeViewModel, playlistLinks = openPlaylist)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeLink(intent)
    }

    private fun takeLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        playlistIdFromLink(intent.dataString, BuildConfig.WEB_BASE_URL)?.let { openPlaylist.value = it }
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

/**
 * When a sheet, menu or dialog closes, Android 8 and older give the screen below focus "downwards",
 * and Compose hands it to the first thing that takes focus while touching: a text field, such as the
 * comment box, which then scrolls into view and wakes the keyboard. In touch mode only a tap (which
 * enters with [FocusDirection.Enter]) may focus something here; keys and D-pad switch the input mode
 * to the keyboard, so moving focus with them works as before.
 */
@Composable
private fun Modifier.noFocusOnWindowReturn(): Modifier {
    val inputMode = LocalInputModeManager.current
    return focusProperties {
        onEnter = {
            if (inputMode.inputMode == InputMode.Touch && requestedFocusDirection != FocusDirection.Enter) {
                cancelFocusChange()
            }
        }
    }.focusGroup()
}
