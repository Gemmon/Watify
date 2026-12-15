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
import kotlinx.coroutines.launch

/**
 * Asks for `POST_NOTIFICATIONS` (Android 13 and later) at the first play, once ever (a flag in [store]).
 * A refusal does not stop the music. Nothing is asked at the start of the app, when the restored state
 * is paused.
 */
@Composable
fun NotificationPermissionEffect(player: PlayerViewModel, store: PlayerStateStore) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { /* a refusal changes nothing */ }
    LaunchedEffect(player, store) {
        // Waits for a play on a screen. Music that already played when the app was opened (in the service)
        // does not count.
        player.state.map { it.isActive }.distinctUntilChanged().dropWhile { it }.filter { it }.first()
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted || store.notificationPermissionAsked()) return@LaunchedEffect
        store.markNotificationPermissionAsked()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
