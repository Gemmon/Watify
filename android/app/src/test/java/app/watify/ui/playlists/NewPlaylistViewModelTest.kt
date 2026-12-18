package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.data.playlists.PlaylistVisibility
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.playlist
import app.watify.ui.testing.problem
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NewPlaylistViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val playlists = FakePlaylistsRepository()

    private fun TestScope.vm(account: FakeAccountRepository = FakeAccountRepository(JAN_IN)) =
        NewPlaylistViewModel(playlists, account, FakeErrorTranslator()).also { collectAll(it.uiState) }

    @Test
    fun `a playlist is created with its title and visibility`() = runTest {
        playlists.createResponses.succeed(playlist("p7"))
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.onTitleChange("  Morning ")
        vm.onVisibilityChange(PlaylistVisibility.Private)
        vm.submit()
        assertEquals(listOf("create(Morning,Private)"), playlists.calls)
        assertEquals(listOf<NewPlaylistEffect>(NewPlaylistEffect.Created("p7")), effects)
    }

    @Test
    fun `a title that is empty or too long is not sent`() = runTest {
        val vm = vm()
        for (title in listOf("", "  ", "x".repeat(101))) {
            vm.onTitleChange(title)
            vm.submit()
            assertNotNull(vm.uiState.value.titleError)
        }
        assertEquals(emptyList<String>(), playlists.calls)
    }

    @Test
    fun `a guest goes to the login screen`() = runTest {
        val vm = vm(FakeAccountRepository())
        val effects = collectAll(vm.effects)
        vm.onTitleChange("Mix")
        vm.submit()
        assertEquals(setOf<NewPlaylistEffect>(NewPlaylistEffect.RequireLogin), effects.toSet())
        assertEquals(emptyList<String>(), playlists.calls)
        assertEquals("Mix", vm.uiState.value.title)
    }

    @Test
    fun `new terms are accepted first and the same form goes on`() = runTest {
        playlists.createResponses.fail(problem(403, "terms-not-accepted"))
        playlists.createResponses.succeed(playlist("p7"))
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.onTitleChange("Mix")
        vm.submit()
        assertEquals(listOf<NewPlaylistEffect>(NewPlaylistEffect.RequireTerms), effects)
        assertFalse(vm.uiState.value.isSaving)
        vm.submit()
        assertEquals(NewPlaylistEffect.Created("p7"), effects.last())
    }

    @Test
    fun `a failure is shown and the form stays`() = runTest {
        playlists.createResponses.fail()
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.onTitleChange("Mix")
        vm.submit()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertEquals("Mix", vm.uiState.value.title)
        assertFalse(vm.uiState.value.isSaving)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `a second tap does not create a second playlist`() = runTest {
        val vm = vm()
        vm.onTitleChange("Mix")
        vm.submit()
        vm.submit()
        assertEquals(1, playlists.calls.size)
    }
}
