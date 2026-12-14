package app.watify.ui.home

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.account.SessionState
import app.watify.data.home.Shelf
import app.watify.data.home.ShelfKind
import app.watify.data.tracks.GenreInfo
import app.watify.data.tracks.TrackSort
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeHomeRepository
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val home = FakeHomeRepository()
    private val tracks = FakeTracksRepository()

    private fun TestScope.vm(account: FakeAccountRepository) =
        HomeViewModel(home, tracks, account, FakeErrorTranslator()).also { collectAll(it.uiState) }

    private fun HomeViewModel.shelf(source: String) = uiState.value.shelves.single { it.source == source }

    private fun TestScope.onboardingVm(): HomeViewModel {
        home.genresResponses.succeed(emptyList())
        tracks.genresResponses.succeed(listOf("Rock", "Jazz", "Pop", "Folk").map { GenreInfo(it, 1, emptyList()) })
        return vm(FakeAccountRepository(JAN_IN))
    }

    @Test
    fun `nothing is asked until the session is known`() = runTest {
        val vm = vm(FakeAccountRepository(SessionState.Loading))
        assertNull(vm.uiState.value.isGuest)
        assertTrue(home.shelfCalls.isEmpty())
        assertTrue(tracks.listCalls.isEmpty())
    }

    @Test
    fun `a guest sees the newest tracks and no shelves`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a")), "c1"))
        tracks.listResponses.succeed(Page(listOf(rec("b"))))
        val vm = vm(FakeAccountRepository())
        assertEquals(true, vm.uiState.value.isGuest)
        vm.loadMore()
        assertEquals(listOf("a", "b"), vm.uiState.value.newTracks.items.map { it.id })
        assertTrue(tracks.listCalls.all { it.sort == TrackSort.New })
        assertEquals(listOf(null, "c1"), tracks.listCalls.map { it.cursor })
        assertTrue(home.shelfCalls.isEmpty())
        assertTrue(home.feedCalls.isEmpty())
        assertNull(vm.uiState.value.onboarding)
    }

    @Test
    fun `a signed-in user gets every shelf with its listen source`() = runTest {
        ShelfKind.entries.forEach { home.shelfResponses.getValue(it).succeed(Shelf(it, listOf(rec(it.name)))) }
        home.feedResponses.succeed(Page(listOf(rec("new"))))
        val vm = vm(FakeAccountRepository(JAN_IN))
        assertEquals(false, vm.uiState.value.isGuest)
        assertEquals(ShelfKind.entries.toSet(), home.shelfCalls.toSet())
        ShelfKind.entries.forEach { kind ->
            assertEquals(listOf(kind.name), vm.shelf(kind.source).tracks?.map { it.id })
        }
        assertEquals(listOf("new"), vm.shelf("feed").tracks?.map { it.id })
    }

    @Test
    fun `a failed shelf does not hide the others`() = runTest {
        home.shelfResponses.getValue(ShelfKind.ForYou).fail()
        home.shelfResponses.getValue(ShelfKind.PopularInGenres).succeed(Shelf(ShelfKind.PopularInGenres, listOf(rec("a"))))
        val vm = vm(FakeAccountRepository(JAN_IN))
        assertEquals(t(ApiFailure.Network), vm.shelf("recs:for_you").error)
        assertEquals(1, vm.shelf("recs:popular_in_genres").tracks?.size)
        assertNull(vm.shelf("recs:popular_in_genres").error)
        assertNull("still loading", vm.shelf("recs:because_you_listened").tracks)
    }

    @Test
    fun `signing in replaces the guest screen`() = runTest {
        tracks.listResponses.succeed(Page(listOf(rec("a"))))
        val account = FakeAccountRepository()
        val vm = vm(account)
        account.session.value = JAN_IN
        assertEquals(false, vm.uiState.value.isGuest)
        assertEquals(ShelfKind.entries.toSet(), home.shelfCalls.toSet())
    }

    @Test
    fun `somebody who has picked genres is not asked again`() = runTest {
        home.genresResponses.succeed(listOf("Rock", "Jazz", "Pop"))
        tracks.genresResponses.succeed(listOf(GenreInfo("Rock", 1, emptyList())))
        val vm = vm(FakeAccountRepository(JAN_IN))
        assertNull(vm.uiState.value.onboarding)
    }

    @Test
    fun `genres can be saved from three on`() = runTest {
        val vm = onboardingVm()
        assertEquals(setOf("Rock", "Jazz", "Pop", "Folk"), vm.uiState.value.onboarding?.genres?.toSet())
        vm.toggleGenre("Rock")
        vm.toggleGenre("Jazz")
        assertFalse(vm.uiState.value.onboarding!!.canSave)
        vm.saveGenres()
        assertTrue(home.setGenresCalls.isEmpty())
        vm.toggleGenre("Pop")
        assertTrue(vm.uiState.value.onboarding!!.canSave)
        vm.toggleGenre("Pop")
        assertEquals(setOf("Rock", "Jazz"), vm.uiState.value.onboarding!!.picked)
    }

    @Test
    fun `saved genres end the onboarding`() = runTest {
        home.setGenresResponses.succeed(listOf("Rock", "Jazz", "Pop"))
        val vm = onboardingVm()
        listOf("Rock", "Jazz", "Pop").forEach(vm::toggleGenre)
        vm.saveGenres()
        assertEquals(setOf("Rock", "Jazz", "Pop"), home.setGenresCalls.single().toSet())
        assertNull(vm.uiState.value.onboarding)
    }

    @Test
    fun `a failed save keeps the picked genres`() = runTest {
        val gate = home.setGenresResponses.enqueueGate()
        val vm = onboardingVm()
        listOf("Rock", "Jazz", "Pop").forEach(vm::toggleGenre)
        vm.saveGenres()
        vm.saveGenres()
        assertEquals(1, home.setGenresCalls.size)
        assertTrue(vm.uiState.value.onboarding!!.isSaving)
        gate.complete(ApiResult.Failure(ApiFailure.Network))
        val onboarding = vm.uiState.value.onboarding
        assertNotNull(onboarding)
        assertEquals(setOf("Rock", "Jazz", "Pop"), onboarding!!.picked)
        assertEquals(t(ApiFailure.Network), onboarding.error)
        assertFalse(onboarding.isSaving)
    }
}
