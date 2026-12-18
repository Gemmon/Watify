package app.watify.ui.social

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.R
import app.watify.ui.common.WatIcons
import app.watify.ui.player.LocalPlayerMessages

/** The heart on the track screen. A failed change goes to the player's snackbar. */
@Composable
fun LikeButton(viewModel: LikeViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val showMessage = LocalPlayerMessages.current
    LaunchedEffect(state.error) {
        state.error?.let {
            showMessage(it)
            viewModel.onErrorShown()
        }
    }
    LikeToggle(liked = state.liked, enabled = state.isEnabled, onToggle = viewModel::toggle, modifier = modifier)
}

@Composable
fun LikeToggle(liked: Boolean, enabled: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    IconToggleButton(
        checked = liked,
        onCheckedChange = { onToggle() },
        enabled = enabled,
        modifier = modifier.alpha(if (enabled) 1f else 0.6f),
    ) {
        Icon(
            if (liked) WatIcons.HeartFilled else WatIcons.Heart,
            contentDescription = if (liked) stringResource(R.string.likes_unlike) else stringResource(R.string.likes_like),
            tint = tint,
            modifier = Modifier.size(28.dp),
        )
    }
}
