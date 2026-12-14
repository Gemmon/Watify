package app.watify.ui.playlists

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.ui.testing.E_DELETED
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakeRecordingsRepository
import app.watify.ui.testing.FakeRecordingsRepository.SearchCall
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.entry
import app.watify.ui.testing.pl
import app.watify.ui.testing.rec
import app.watify.ui.testing.recs
import app.watify.ui.testing.t
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** AR1–AR11 w docs/mobile-spec.md (`resultsLimit` = 20). */
@OptIn(ExperimentalCoroutinesApi::class)
class AddRecordingsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val pid = "p1"
    private val recordings = FakeRecordingsRepository()
    private val playlists = FakePlaylistsRepository()

    private val tooShort = "Wpisz co najmniej 2 znaki"
    private val tooLong = "Wpisz najwyżej 100 znaków"

    private val latest = recs(10, 5)

    private fun page(items: List<Recording>, total: Int = items.size) =
        ApiResult.Success(RecordingPage(items, total, 0))

    private fun TestScope.create(withLatest: Boolean = true): AddRecordingsViewModel {
        if (withLatest) recordings.listResponses.enqueue(page(latest))
        val vm = AddRecordingsViewModel(pid, recordings, playlists, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.search(vm: AddRecordingsViewModel, text: String) {
        vm.onQueryChange(text)
        vm.submit()
        advanceUntilIdle()
    }

    @Test
    fun `AR1 utworzenie VM pobiera najnowsze`() = runTest {
        val gate = recordings.listResponses.enqueueGate()
        val vm = create(withLatest = false)
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(listOf(20 to 0), recordings.listCalls)

        gate.complete(page(latest, total = 100))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(latest, s.results)
        assertNull(s.submittedQuery)
        assertFalse(s.isLoading)
        assertNull(s.error)
    }

    @Test
    fun `AR2 porazka najnowszych, potem retry`() = runTest {
        val f = ApiFailure.Network
        recordings.listResponses.enqueue(ApiResult.Failure(f))
        val vm = create(withLatest = false)
        var s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)

        val gate = recordings.listResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.error)
        assertTrue(s.isLoading)
        assertEquals(listOf(20 to 0, 20 to 0), recordings.listCalls)

        gate.complete(page(latest))
        advanceUntilIdle()
        assertEquals(latest, vm.uiState.value.results)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `AR2 retry po bledzie wyszukiwania powtarza search`() = runTest {
        val vm = create()
        recordings.searchResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        search(vm, "jazz")
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)

        recordings.searchResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf(SearchCall("jazz", 20, 0), SearchCall("jazz", 20, 0)), recordings.searchCalls)
        assertEquals(listOf(20 to 0), recordings.listCalls)
        assertTrue(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `AR2 retry bez bledu ignorowane`() = runTest {
        val vm = create()
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf(20 to 0), recordings.listCalls)
        assertTrue(recordings.searchCalls.isEmpty())
    }

    @Test
    fun `AR3 onQueryChange bez wywolan`() = runTest {
        val vm = create()
        search(vm, " a ")
        assertEquals(tooShort, vm.uiState.value.queryError)

        vm.onQueryChange("ja")
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals("ja", s.query)
        assertNull(s.queryError)
        assertEquals(listOf(20 to 0), recordings.listCalls)
        assertTrue(recordings.searchCalls.isEmpty())
    }

    @Test
    fun `AR4 za krotka i za dluga fraza`() = runTest {
        val vm = create()
        search(vm, " a ")
        assertEquals(tooShort, vm.uiState.value.queryError)
        assertEquals(latest, vm.uiState.value.results)

        search(vm, "x".repeat(101))
        assertEquals(tooLong, vm.uiState.value.queryError)
        assertEquals(latest, vm.uiState.value.results)
        assertNull(vm.uiState.value.submittedQuery)

        assertTrue(recordings.searchCalls.isEmpty())
        assertEquals(listOf(20 to 0), recordings.listCalls)
    }

    @Test
    fun `AR5 wyszukanie frazy`() = runTest {
        val vm = create()
        val gate = recordings.searchResponses.enqueueGate()
        search(vm, "  jazz ")
        var s = vm.uiState.value
        assertEquals("jazz", s.submittedQuery)
        assertTrue(s.isLoading)
        assertNull(s.error)
        assertEquals(listOf(SearchCall("jazz", 20, 0)), recordings.searchCalls)

        val found = listOf(rec("j1"), rec("j2"))
        gate.complete(page(found))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(found, s.results)
        assertFalse(s.isLoading)
    }

    @Test
    fun `AR6 puste pole po wyszukaniu wraca do najnowszych`() = runTest {
        val vm = create()
        recordings.searchResponses.enqueue(page(listOf(rec("j1"))))
        search(vm, "  jazz ")

        recordings.listResponses.enqueue(page(latest))
        search(vm, "")
        val s = vm.uiState.value
        assertNull(s.submittedQuery)
        assertEquals(listOf(20 to 0, 20 to 0), recordings.listCalls)
        assertEquals(latest, s.results)
    }

    @Test
    fun `AR7 spozniona odpowiedz starego zadania ignorowana`() = runTest {
        val vm = create()
        val oldGate = recordings.searchResponses.enqueueGate()
        search(vm, "jazz")
        val newGate = recordings.searchResponses.enqueueGate()
        search(vm, "rock")

        oldGate.complete(page(listOf(rec("j1"))))
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(latest, s.results)
        assertTrue(s.isLoading)
        assertNull(s.error)

        val rock = listOf(rec("k1"))
        newGate.complete(page(rock))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(rock, s.results)
        assertFalse(s.isLoading)
        assertEquals("rock", s.submittedQuery)
    }

    @Test
    fun `AR7 spozniona porazka starego zadania ignorowana`() = runTest {
        val vm = create()
        val oldGate = recordings.searchResponses.enqueueGate()
        search(vm, "jazz")
        val rock = listOf(rec("k1"))
        recordings.searchResponses.enqueue(page(rock))
        search(vm, "rock")

        oldGate.complete(ApiResult.Failure(ApiFailure.Network))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(rock, s.results)
        assertNull(s.error)
        assertFalse(s.isLoading)
    }

    @Test
    fun `AR8 onPlaylist ustala obecne nagrania i limit`() = runTest {
        val vm = create()
        vm.onPlaylist(pl("u1", listOf(entry(1), E_DELETED)))
        advanceUntilIdle()
        assertEquals(setOf("r1"), vm.uiState.value.presentIds)
        assertFalse(vm.uiState.value.isFull)

        vm.onPlaylist(pl("u1", listOf(entry(1), E_DELETED), itemCount = 200))
        advanceUntilIdle()
        assertEquals(setOf("r1"), vm.uiState.value.presentIds)
        assertTrue(vm.uiState.value.isFull)
    }

    @Test
    fun `AR9 dodanie nagrania`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        vm.onPlaylist(pl("u1", listOf(entry(1))))
        val r = latest[2]
        val gate = playlists.addItemResponses.enqueueGate()
        vm.add(r)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(r.id, s.addingId)
        assertNull(s.addError)
        assertEquals(listOf(pid to r.id), playlists.addItemCalls)

        val e = PlaylistEntry("e-new", r)
        gate.complete(ApiResult.Success(e))
        advanceUntilIdle()
        s = vm.uiState.value
        assertNull(s.addingId)
        assertTrue(r.id in s.presentIds)
        assertEquals(listOf<AddRecordingsEffect>(AddRecordingsEffect.Added(e)), effects)
        assertEquals(latest, s.results)
    }

    @Test
    fun `AR9 dodanie czysci wczesniejszy addError`() = runTest {
        val vm = create()
        playlists.addItemResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.add(latest[0])
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.addError)

        playlists.addItemResponses.enqueueGate()
        vm.add(latest[1])
        advanceUntilIdle()
        assertNull(vm.uiState.value.addError)
    }

    @Test
    fun `AR10 porazka addItem`() = runTest {
        val vm = create()
        val effects = collectAll(vm.effects)
        val f = ApiFailure.Http(409, """{"detail":"Playlist is full"}""")
        playlists.addItemResponses.enqueue(ApiResult.Failure(f))
        vm.add(latest[0])
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.addError)
        assertNull(s.addingId)
        assertFalse(latest[0].id in s.presentIds)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `AR11 add w trakcie innego dodawania ignorowane`() = runTest {
        val vm = create()
        playlists.addItemResponses.enqueueGate()
        vm.add(latest[0])
        advanceUntilIdle()
        vm.add(latest[1])
        advanceUntilIdle()
        assertEquals(listOf(pid to latest[0].id), playlists.addItemCalls)
        assertEquals(latest[0].id, vm.uiState.value.addingId)
    }

    @Test
    fun `AR11 add nagrania juz obecnego ignorowane`() = runTest {
        val vm = create()
        vm.onPlaylist(pl("u1", listOf(PlaylistEntry("e9", latest[0]))))
        vm.add(latest[0])
        advanceUntilIdle()
        assertTrue(playlists.addItemCalls.isEmpty())
        assertNull(vm.uiState.value.addingId)
    }

    @Test
    fun `AR11 add przy pelnej playliscie ignorowane`() = runTest {
        val vm = create()
        vm.onPlaylist(pl("u1", listOf(entry(1)), itemCount = 200))
        vm.add(latest[0])
        advanceUntilIdle()
        assertTrue(playlists.addItemCalls.isEmpty())
        assertNull(vm.uiState.value.addingId)
    }
}
