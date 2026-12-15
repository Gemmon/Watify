package app.watify.ui.theme

import app.watify.core.settings.ThemeChoice
import app.watify.ui.testing.FakeSettingsStore
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * TV1–TV3 w docs/mobile-spec.md (fałszywy `SettingsStore`). `theme` zbierany w tle, jak robi
 * to MainActivity — test nie zakłada, czy lustro jest gorące, czy aktywne tylko przy subskrypcji.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ThemeViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val settings = FakeSettingsStore(loadResult = ThemeChoice.Dark)

    // LUKA: spec nie mówi, czy `theme` ma być gorące (Eagerly) — test subskrybuje je jak ekran.
    @Test
    fun `TV1 utworzenie VM wczytuje wybor`() = runTest {
        val gate = CompletableDeferred<Unit>()
        settings.loadGate = gate
        val vm = ThemeViewModel(settings)
        collectAll(vm.theme)
        advanceUntilIdle()
        assertEquals(1, settings.loadCount)
        assertNull(vm.theme.value)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ThemeChoice.Dark, vm.theme.value)
        assertEquals(1, settings.loadCount)
    }

    @Test
    fun `TV2 select zapisuje wybor`() = runTest {
        settings.loadResult = ThemeChoice.System
        val vm = ThemeViewModel(settings)
        collectAll(vm.theme)
        advanceUntilIdle()

        vm.select(ThemeChoice.Dark)
        advanceUntilIdle()
        assertEquals(listOf(ThemeChoice.Dark), settings.setThemeCalls)
        assertEquals(ThemeChoice.Dark, vm.theme.value)
    }

    @Test
    fun `TV3 theme podaza za zmianami z zewnatrz`() = runTest {
        val vm = ThemeViewModel(settings)
        collectAll(vm.theme)
        advanceUntilIdle()
        assertEquals(ThemeChoice.Dark, vm.theme.value)

        settings.theme.value = ThemeChoice.Light
        advanceUntilIdle()
        assertEquals(ThemeChoice.Light, vm.theme.value)

        settings.theme.value = ThemeChoice.System
        advanceUntilIdle()
        assertEquals(ThemeChoice.System, vm.theme.value)
    }
}
