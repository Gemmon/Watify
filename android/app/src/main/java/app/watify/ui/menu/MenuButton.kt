package app.watify.ui.menu

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import app.watify.R

/** Opens the drawer; provided by WatifyNavHost. */
val LocalOpenMenu = staticCompositionLocalOf<() -> Unit> { {} }

/** Only on main screens (M1). */
@Composable
fun MenuButton() {
    val openMenu = LocalOpenMenu.current
    IconButton(onClick = openMenu) {
        Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.menu_open_the_menu))
    }
}

/** For detail and form screens, which have no menu (M1). */
@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.menu_back))
    }
}
