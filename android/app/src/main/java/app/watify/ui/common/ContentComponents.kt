package app.watify.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.watify.data.recordings.Visibility

/** Znaczek „Niepubliczne” przy nagraniu `unlisted` ([text] = „Niepubliczna” dla playlisty). */
@Composable
fun VisibilityBadge(modifier: Modifier = Modifier, text: String = UNLISTED_BADGE) {
    // Web: rounded-full bg-ink-100 text-ink-700 / dark:bg-white/10 dark:text-ink-200.
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.secondary,
        shape = CircleShape,
        modifier = modifier,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/**
 * Wybór widoczności (radio) z podpowiedzią dla `unlisted` — wgrywanie i edycja nagrania; dla playlist
 * [label] = [playlistVisibilityLabel], [unlistedHint] = [PLAYLIST_UNLISTED_HINT].
 */
@Composable
fun VisibilityChooser(
    selected: Visibility,
    onSelect: (Visibility) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    label: (Visibility) -> String = ::visibilityLabel,
    unlistedHint: String = UNLISTED_HINT,
) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Widoczność", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        VISIBILITY_OPTIONS.forEach { option ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = option == selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Kliknięcie obsługuje cały wiersz (większy cel dotyku, jeden węzeł dla TalkBack).
                RadioButton(selected = option == selected, onClick = null, enabled = enabled)
                Text(label(option), modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (selected == Visibility.Unlisted) {
            Text(
                unlistedHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
