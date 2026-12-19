package app.watify.ui.common

import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.watify.R
import app.watify.ui.theme.action
import app.watify.ui.theme.onAction

/** Plays a list from its start; while it is in the player, pauses and resumes it (Y6). */
@Composable
internal fun PlayAllButton(isPlaying: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledIconButton(
        onClick = onClick,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.action,
            contentColor = MaterialTheme.colorScheme.onAction,
        ),
        modifier = modifier.size(56.dp),
    ) {
        Icon(
            if (isPlaying) WatIcons.Pause else WatIcons.Play,
            contentDescription = stringResource(if (isPlaying) R.string.player_pause else R.string.playlist_play_all),
            modifier = Modifier.size(28.dp),
        )
    }
}
