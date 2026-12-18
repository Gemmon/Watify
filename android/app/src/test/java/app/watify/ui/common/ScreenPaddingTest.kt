package app.watify.ui.common

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenPaddingTest {
    private val scaffold = PaddingValues(start = 5.dp, top = 64.dp, end = 7.dp, bottom = 48.dp)

    @Test
    fun `a list adds only the bottom of the Scaffold to its own spacing`() {
        val padding = listPadding(scaffold)
        assertEquals(8.dp, padding.calculateTopPadding())
        assertEquals(56.dp, padding.calculateBottomPadding())
        assertEquals(16.dp, padding.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(16.dp, padding.calculateEndPadding(LayoutDirection.Ltr))
    }

    @Test
    fun `a list can keep more room at its end`() {
        assertEquals(144.dp, listPadding(scaffold, bottom = 96.dp).calculateBottomPadding())
    }

    @Test
    fun `without a bar below the list keeps its own spacing`() {
        assertEquals(16.dp, listPadding(PaddingValues(), top = 16.dp).calculateBottomPadding())
    }
}
