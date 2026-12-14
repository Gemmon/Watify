package app.watify.ui.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.watify.player.queue.PlayerStateStore
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * U6 — prośba o `POST_NOTIFICATIONS` (Android 13+) przy pierwszym Play z dowolnego miejsca: gdy `isActive` po
 * raz pierwszy staje się `true`, brak zgody i `!notificationPermissionAsked()`. Jednorazowo (flaga w [store]);
 * odmowa nie blokuje grania. Przy starcie aplikacji nie pytamy (przywrócony stan jest wstrzymany).
 */
@Composable
fun NotificationPermissionEffect(player: PlayerViewModel, store: PlayerStateStore) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { /* odmowa nie blokuje */ }
    LaunchedEffect(player, store) {
        // Czekamy na przejście w „chcę grać” (Play w UI). Granie trwające już przy wejściu do aplikacji (serwis
        // grał w tle) pomijamy — to nie jest Play w tej sesji UI.
        player.state.map { it.isActive }.distinctUntilChanged().dropWhile { it }.filter { it }.first()
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted || store.notificationPermissionAsked()) return@LaunchedEffect
        store.markNotificationPermissionAsked()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
