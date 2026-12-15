package app.watify.ui.menu

import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.semantics.contentDescription

/** Opens the drawer; provided by WatifyNavHost. */
val LocalOpenMenu = staticCompositionLocalOf<() -> Unit> { {} }

/** Only on main screens (M1). */
@Composable
fun MenuButton() {
    val openMenu = LocalOpenMenu.current
    IconButton(onClick = openMenu) {
        Icon(Icons.Filled.Menu, contentDescription = "Open the menu")
    }
}

/** For detail and form screens, which have no menu (M1). */
@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
    }
}

/** For a main screen other than Home. */
@Composable
fun BackAndMenuButtons(onBack: () -> Unit) {
    Row {
        BackButton(onBack)
        MenuButton()
    }
}
