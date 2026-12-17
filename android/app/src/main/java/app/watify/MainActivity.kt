package app.watify

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.watify.core.settings.applyLanguage
import app.watify.data.account.SessionState
import app.watify.ui.navigation.WatifyNavHost
import app.watify.ui.theme.ThemeViewModel
import app.watify.ui.theme.WatifyTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as WatifyApp).container
        lifecycleScope.launch {
            container.accountRepository.session
                .map { (it as? SessionState.LoggedIn)?.user?.let { user -> user.id to user.locale } }
                .distinctUntilChanged()
                .collect { account ->
                    if (account != appliedAccountLocale) {
                        appliedAccountLocale = account
                        account?.second?.let(::applyLanguage)
                    }
                }
        }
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

    private companion object {
        // AppCompat can recreate the activity while the same account is still signed in.
        var appliedAccountLocale: Pair<String, String?>? = null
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
