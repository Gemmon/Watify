package app.watify.ui.menu

import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Otwiera szufladę nawigacji (dostarcza WatifyNavHost; poza nim — nic). */
val LocalOpenMenu = staticCompositionLocalOf<() -> Unit> { {} }

/** ☰ „Otwórz menu” — w górnym pasku każdego ekranu. */
@Composable
fun MenuButton() {
    val openMenu = LocalOpenMenu.current
    IconButton(onClick = openMenu) {
        Icon(Icons.Filled.Menu, contentDescription = "Otwórz menu")
    }
}

/** Strzałka „Wstecz” — `navigationIcon` szczegółów i formularzy (bez menu). */
@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Wstecz")
    }
}

/** `navigationIcon` głównego okna innego niż start: strzałka „Wstecz”, obok ☰. */
@Composable
fun BackAndMenuButtons(onBack: () -> Unit) {
    Row {
        BackButton(onBack)
        MenuButton()
    }
}
