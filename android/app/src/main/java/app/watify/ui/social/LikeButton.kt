package app.watify.ui.social

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.ui.common.likesLabel
import app.watify.ui.player.LocalPlayerMessages
import app.watify.ui.theme.TABULAR_NUMS
import app.watify.ui.theme.isDark

/**
 * Serduszko z licznikiem w wierszu akcji odtwarzacza (etap 7). Logika bez zmian ([LikeViewModel.toggle]; gość →
 * efekt logowania). Błąd zmiany pokazuje Snackbar odtwarzacza — w wierszu akcji nie ma na niego miejsca.
 */
@Composable
fun LikeButton(viewModel: LikeViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val showMessage = LocalPlayerMessages.current
    LaunchedEffect(state.error) { state.error?.let(showMessage) }
    LikeToggle(
        liked = state.liked,
        count = state.count,
        enabled = !state.isPending,
        onToggle = viewModel::toggle,
        modifier = modifier,
    )
}

/**
 * Bezstanowe serduszko: ikona serca (pełne, różowe ⇔ [liked]) i licznik. Dla TalkBack jeden węzeł —
 * „Polubienia (3 polubienia)”, stan „Polubione” / „Niepolubione”, akcja „Polub” / „Cofnij polubienie”.
 */
@Composable
fun LikeToggle(liked: Boolean, count: Int, enabled: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.isDark
    val tint = when {
        liked -> if (dark) Rose400 else Rose500
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = if (liked) "Cofnij polubienie" else "Polub",
                onClick = onToggle,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "Polubienia (${likesLabel(count)})"
                stateDescription = if (liked) "Polubione" else "Niepolubione"
            }
            .alpha(if (enabled) 1f else 0.6f)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(28.dp),
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TABULAR_NUMS),
            fontWeight = FontWeight.SemiBold,
            color = if (liked) tint else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

// Róże Tailwinda (polubione w webie).
private val Rose400 = Color(0xFFFB7185)
private val Rose500 = Color(0xFFF43F5E)
