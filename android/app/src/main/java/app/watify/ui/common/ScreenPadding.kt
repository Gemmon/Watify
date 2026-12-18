package app.watify.ui.common

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// A list goes on under the navigation bar: the box around it takes the Scaffold's padding without the bottom,
// and the list adds the bottom after its last row, so that row can still be scrolled above the bar.

/** For the box around a list; the list itself takes [listPadding]. */
@Composable
fun PaddingValues.exceptBottom(): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(direction),
        top = calculateTopPadding(),
        end = calculateEndPadding(direction),
    )
}

/** The `contentPadding` of a list in a box with [exceptBottom]; [scaffold] is the padding the Scaffold gave. */
fun listPadding(scaffold: PaddingValues, horizontal: Dp = 16.dp, top: Dp = 8.dp, bottom: Dp = top): PaddingValues =
    PaddingValues(
        start = horizontal,
        top = top,
        end = horizontal,
        bottom = bottom + scaffold.calculateBottomPadding(),
    )
