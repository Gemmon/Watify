package app.watify.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// Wspólne kawałki interfejsu odtwarzacza dla ekranów (U3–U5, RT). „Dodaj do kolejki” na listach jest pozycją
// menu „⋮” wiersza (`recordingMenuItems` w ui/recordings/RecordingListParts.kt).

const val ENQUEUED_MESSAGE = "Dodano do kolejki"

/**
 * Komunikaty odtwarzacza (Snackbar nad mini-odtwarzaczem, w korzeniu `WatifyNavHost`). Ekrany wołają ją np.
 * po „Dodaj do kolejki”; domyślnie (podgląd) — nic.
 */
val LocalPlayerMessages = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * Id nagrania bieżącego utworu kolejki (wyróżnienie na listach). Obserwuje tylko zmianę bieżącego, nie pozycję
 * odtwarzania — lista nie przerysowuje się co pół sekundy. Bez [player] (podgląd) — null.
 */
@Composable
fun currentRecordingId(player: PlayerViewModel?): String? {
    if (player == null) return null
    val flow = remember(player) { player.state.map { it.current?.id }.distinctUntilChanged() }
    val initial = remember(player) { player.state.value.current?.id }
    val id by flow.collectAsStateWithLifecycle(initialValue = initial)
    return id
}
