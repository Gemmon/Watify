package app.watify.ui.profile

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.account.User
import app.watify.data.recordings.Recording
import app.watify.data.recordings.RecordingPage
import app.watify.data.recordings.Visibility
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeUsersRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.rec
import app.watify.ui.testing.recs
import app.watify.ui.testing.t
import app.watify.ui.testing.userProfile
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

/** PF1–PF10 w docs/mobile-spec.md; nagrania stronicowane jak LS. Oglądany profil = JAN (u1). */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val uid = JAN.id
    private val other = User(id = "u2", email = "ola@example.com", displayName = "Ola")
    private val users = FakeUsersRepository()
    private val account = FakeAccountRepository(SessionState.Guest)

    private val profile = userProfile(id = uid)

    private fun page(items: List<Recording>, total: Int, offset: Int = 0) =
        ApiResult.Success(RecordingPage(items, total, offset))

    private fun call(offset: Int) = Triple(uid, 20, offset)

    private fun TestScope.create(session: SessionState = SessionState.Guest): ProfileViewModel {
        account.session.value = session
        val vm = ProfileViewModel(uid, users, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Profil wczytany, nagrania: 20 z 45. */
    private fun TestScope.loaded(session: SessionState = SessionState.Guest): ProfileViewModel {
        users.profileResponses.enqueue(ApiResult.Success(profile))
        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        return create(session)
    }

    // --- Profil ---

    @Test
    fun `PF1 utworzenie VM laduje profil i nagrania`() = runTest {
        users.profileResponses.enqueueGate()
        users.recordingsResponses.enqueueGate()
        val vm = create()
        val s = vm.uiState.value
        assertTrue(s.isLoading)
        assertTrue(s.recordings.isLoading)
        assertEquals(listOf(uid), users.profileCalls)
        assertEquals(listOf(call(0)), users.recordingsCalls)
    }

    @Test
    fun `PF2 profil wczytany`() = runTest {
        val vm = loaded()
        val s = vm.uiState.value
        assertEquals(profile, s.profile)
        assertFalse(s.isLoading)
        assertFalse(s.notFound)
        assertNull(s.error)
    }

    @Test
    fun `PF3 404 profilu`() = runTest {
        users.profileResponses.enqueue(ApiResult.Failure(ApiFailure.Http(404, """{"detail":"User not found"}""")))
        users.recordingsResponses.enqueueGate()
        val vm = create()
        val s = vm.uiState.value
        assertTrue(s.notFound)
        assertFalse(s.isLoading)
        assertNull(s.error)
        assertNull(s.profile)
    }

    @Test
    fun `PF4 inna porazka profilu`() = runTest {
        val f = ApiFailure.Http(500, null)
        users.profileResponses.enqueue(ApiResult.Failure(f))
        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        val vm = create()
        val s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isLoading)
        assertFalse(s.notFound)
    }

    @Test
    fun `PF5 retry po bledzie profilu pobiera tylko profil, gdy nagrania sie wczytaly`() = runTest {
        users.profileResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        val vm = create()

        val gate = users.profileResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertNull(s.error)
        assertTrue(s.isLoading)
        assertEquals(listOf(uid, uid), users.profileCalls)
        assertEquals(listOf(call(0)), users.recordingsCalls)
        assertEquals(recs(0, 20), s.recordings.items)

        gate.complete(ApiResult.Success(profile))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(profile, s.profile)
        assertFalse(s.isLoading)
    }

    @Test
    fun `PF5 retry ponawia tez nagrania, gdy i one sie nie wczytaly`() = runTest {
        users.profileResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        users.recordingsResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()

        users.profileResponses.enqueue(ApiResult.Success(profile))
        val gate = users.recordingsResponses.enqueueGate()
        vm.retry()
        advanceUntilIdle()
        assertEquals(listOf(uid, uid), users.profileCalls)
        assertEquals(listOf(call(0), call(0)), users.recordingsCalls)
        assertTrue(vm.uiState.value.recordings.isLoading)
        assertNull(vm.uiState.value.recordings.error)

        gate.complete(page(recs(0, 20), total = 45))
        advanceUntilIdle()
        val r = vm.uiState.value.recordings
        assertEquals(recs(0, 20), r.items)
        assertFalse(r.isLoading)
        assertNull(r.error)
    }

    @Test
    fun `PF5 retry bez bledu profilu ignorowane`() = runTest {
        val vm = loaded()
        vm.retry()
        advanceUntilIdle()
        assertEquals(1, users.profileCalls.size)
        assertEquals(1, users.recordingsCalls.size)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `PF5 retry w trakcie ladowania profilu ignorowane`() = runTest {
        users.profileResponses.enqueueGate()
        users.recordingsResponses.enqueueGate()
        val vm = create()
        vm.retry()
        advanceUntilIdle()
        assertEquals(1, users.profileCalls.size)
        assertEquals(1, users.recordingsCalls.size)
    }

    // --- PF6: nagrania jak LS2–LS13 ---

    @Test
    fun `PF6 LS2 pierwsza strona nagran`() = runTest {
        val vm = loaded()
        val r = vm.uiState.value.recordings
        assertEquals(recs(0, 20), r.items)
        assertFalse(r.isLoading)
        assertFalse(r.endReached)
        assertNull(r.error)
    }

    @Test
    fun `PF6 LS3 brak nagran`() = runTest {
        users.profileResponses.enqueue(ApiResult.Success(profile))
        users.recordingsResponses.enqueue(page(emptyList(), total = 0))
        val vm = create()
        val r = vm.uiState.value.recordings
        assertTrue(r.items.isEmpty())
        assertTrue(r.endReached)
        assertNull(r.error)
        assertFalse(r.isLoading)
    }

    @Test
    fun `PF6 LS4 blad nagran nie dotyka profilu`() = runTest {
        val f = ApiFailure.Http(500, null)
        users.profileResponses.enqueue(ApiResult.Success(profile))
        users.recordingsResponses.enqueue(ApiResult.Failure(f))
        val vm = create()
        val s = vm.uiState.value
        assertEquals(t(f), s.recordings.error)
        assertFalse(s.recordings.isLoading)
        assertTrue(s.recordings.items.isEmpty())
        assertNull(s.error)
        assertEquals(profile, s.profile)
    }

    @Test
    fun `PF6 LS6 loadMore dokleja strone`() = runTest {
        val vm = loaded()
        val gate = users.recordingsResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.recordings.isLoadingMore)
        assertEquals(call(20), users.recordingsCalls.last())

        gate.complete(page(recs(20, 20), total = 45, offset = 20))
        advanceUntilIdle()
        val r = vm.uiState.value.recordings
        assertEquals(recs(0, 40), r.items)
        assertFalse(r.isLoadingMore)
        assertEquals(1, users.profileCalls.size)
    }

    @Test
    fun `PF6 LS7 ostatnia strona konczy liste`() = runTest {
        val vm = loaded()
        users.recordingsResponses.enqueue(page(recs(20, 20), total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        users.recordingsResponses.enqueue(page(recs(40, 5), total = 45, offset = 40))
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(call(40), users.recordingsCalls.last())
        val r = vm.uiState.value.recordings
        assertEquals(recs(0, 45), r.items)
        assertTrue(r.endReached)

        val calls = users.recordingsCalls.size
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(calls, users.recordingsCalls.size)
    }

    @Test
    fun `PF6 LS8 loadMore w trakcie pierwszego ladowania ignorowane`() = runTest {
        users.profileResponses.enqueue(ApiResult.Success(profile))
        users.recordingsResponses.enqueueGate()
        val vm = create()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, users.recordingsCalls.size)
    }

    @Test
    fun `PF6 LS8 loadMore w trakcie doladowania ignorowane`() = runTest {
        val vm = loaded()
        users.recordingsResponses.enqueueGate()
        vm.loadMore()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(2, users.recordingsCalls.size)
    }

    @Test
    fun `PF6 LS8 loadMore w trakcie odswiezania ignorowane`() = runTest {
        val vm = loaded()
        users.profileResponses.enqueueGate()
        users.recordingsResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(call(0), call(0)), users.recordingsCalls)
    }

    @Test
    fun `PF6 LS9 blad doladowania i ponowienie tego samego offsetu`() = runTest {
        val vm = loaded()
        val f = ApiFailure.Network
        users.recordingsResponses.enqueue(ApiResult.Failure(f))
        vm.loadMore()
        advanceUntilIdle()
        var r = vm.uiState.value.recordings
        assertEquals(t(f), r.loadMoreError)
        assertEquals(recs(0, 20), r.items)
        assertFalse(r.isLoadingMore)

        users.recordingsResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        r = vm.uiState.value.recordings
        assertNull(r.loadMoreError)
        assertEquals(listOf(call(0), call(20), call(20)), users.recordingsCalls)
    }

    @Test
    fun `PF6 LS10 refresh zastepuje nagrania`() = runTest {
        val vm = loaded()
        users.recordingsResponses.enqueue(page(recs(20, 20), total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()

        users.profileResponses.enqueue(ApiResult.Success(profile))
        users.recordingsResponses.enqueue(page(listOf(rec("n1")), total = 1))
        vm.refresh()
        advanceUntilIdle()
        val r = vm.uiState.value.recordings
        assertEquals(listOf(rec("n1")), r.items)
        assertTrue(r.endReached)
        assertNull(r.error)
        assertNull(r.loadMoreError)
        assertFalse(r.isRefreshing)
    }

    @Test
    fun `PF6 LS11 blad odswiezenia nagran zostawia liste`() = runTest {
        val vm = loaded()
        val f = ApiFailure.Http(500, null)
        users.profileResponses.enqueue(ApiResult.Success(profile))
        users.recordingsResponses.enqueue(ApiResult.Failure(f))
        vm.refresh()
        advanceUntilIdle()
        val r = vm.uiState.value.recordings
        assertEquals(recs(0, 20), r.items)
        assertEquals(t(f), r.error)
        assertFalse(r.isRefreshing)
    }

    @Test
    fun `PF6 LS12 duplikat na kolejnej stronie pominiety`() = runTest {
        val vm = loaded()
        users.recordingsResponses.enqueue(page(listOf(rec("r19")) + recs(20, 19), total = 45, offset = 20))
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(recs(0, 39), vm.uiState.value.recordings.items)

        users.recordingsResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(call(40), users.recordingsCalls.last())
    }

    @Test
    fun `PF6 LS13 loadMore po bledzie pierwszego ladowania ignorowane`() = runTest {
        users.profileResponses.enqueue(ApiResult.Success(profile))
        users.recordingsResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        val vm = create()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, users.recordingsCalls.size)
    }

    @Test
    fun `PF6 nagrania niezaleznie od stanu profilu`() = runTest {
        users.profileResponses.enqueueGate()
        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        val vm = create()
        var s = vm.uiState.value
        assertTrue(s.isLoading)
        assertEquals(recs(0, 20), s.recordings.items)
        assertFalse(s.recordings.isLoading)

        users.recordingsResponses.enqueueGate()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(call(20), users.recordingsCalls.last())
        s = vm.uiState.value
        assertTrue(s.recordings.isLoadingMore)
    }

    // --- PF7–PF8: sesja ---

    /** Osobne repozytoria — VM z poprzedniego przypadku nie reaguje na zmianę sesji następnego. */
    private fun TestScope.isOwnFor(session: SessionState): Boolean {
        val u = FakeUsersRepository()
        u.profileResponses.enqueue(ApiResult.Success(profile))
        u.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        val vm = ProfileViewModel(uid, u, FakeAccountRepository(session), FakeErrorTranslator())
        advanceUntilIdle()
        return vm.uiState.value.isOwn
    }

    @Test
    fun `PF7 isOwn wg sesji`() = runTest {
        assertTrue(isOwnFor(SessionState.LoggedIn(JAN)))
        assertFalse(isOwnFor(SessionState.LoggedIn(other)))
        assertFalse(isOwnFor(SessionState.Guest))
        assertFalse(isOwnFor(SessionState.Loading))
    }

    @Test
    fun `PF7 isOwn sledzi zmiany sesji`() = runTest {
        val vm = loaded(SessionState.Guest)
        assertFalse(vm.uiState.value.isOwn)

        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isOwn)

        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        account.session.value = SessionState.LoggedIn(other)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isOwn)

        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isOwn)
    }

    @Test
    fun `PF8 zalogowanie wlasciciela odswieza nagrania bez profilu`() = runTest {
        val vm = loaded(SessionState.Guest)
        val gate = users.recordingsResponses.enqueueGate()
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(listOf(call(0), call(0)), users.recordingsCalls)
        assertEquals(1, users.profileCalls.size)
        assertTrue(vm.uiState.value.recordings.isRefreshing)
        assertFalse(vm.uiState.value.recordings.isLoading)

        val withUnlisted = recs(0, 20) + rec("hidden", ownerId = uid, visibility = Visibility.Unlisted)
        gate.complete(page(withUnlisted, total = 46))
        advanceUntilIdle()
        val r = vm.uiState.value.recordings
        assertEquals(withUnlisted, r.items)
        assertFalse(r.isRefreshing)
    }

    @Test
    fun `PF8 wylogowanie odswieza nagrania`() = runTest {
        val vm = loaded(SessionState.LoggedIn(JAN))
        users.recordingsResponses.enqueue(page(recs(0, 3), total = 3))
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(listOf(call(0), call(0)), users.recordingsCalls)
        assertEquals(1, users.profileCalls.size)
        assertEquals(recs(0, 3), vm.uiState.value.recordings.items)
    }

    @Test
    fun `PF8 Loading do pierwszego stanu (zalogowany) bez dodatkowego wywolania`() = runTest {
        val vm = loaded(SessionState.Loading)
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(1, users.recordingsCalls.size)
        assertEquals(1, users.profileCalls.size)
        assertEquals(recs(0, 20), vm.uiState.value.recordings.items)
    }

    @Test
    fun `PF8 Loading do pierwszego stanu (gosc) bez dodatkowego wywolania`() = runTest {
        val vm = loaded(SessionState.Loading)
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        assertEquals(1, users.recordingsCalls.size)
        assertEquals(1, users.profileCalls.size)
        assertEquals(recs(0, 20), vm.uiState.value.recordings.items)
    }

    @Test
    fun `PF8 Loading do pierwszego stanu w trakcie ladowania bez dodatkowego wywolania`() = runTest {
        users.profileResponses.enqueueGate()
        users.recordingsResponses.enqueueGate()
        create(SessionState.Loading)
        account.session.value = SessionState.LoggedIn(JAN)
        advanceUntilIdle()
        assertEquals(1, users.recordingsCalls.size)
        assertEquals(1, users.profileCalls.size)
    }

    // --- PF9–PF10: odświeżanie ---

    @Test
    fun `PF9 refresh pobiera profil i pierwsza strone bez isLoading`() = runTest {
        val vm = loaded()
        val p = users.profileResponses.enqueueGate()
        val r = users.recordingsResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(listOf(uid, uid), users.profileCalls)
        assertEquals(listOf(call(0), call(0)), users.recordingsCalls)
        assertFalse(s.isLoading)
        assertEquals(profile, s.profile)
        assertTrue(s.recordings.isRefreshing)
        assertFalse(s.recordings.isLoading)

        val renamed = userProfile(id = uid, displayName = "Jan Nowy", recordingCount = 1)
        p.complete(ApiResult.Success(renamed))
        r.complete(page(listOf(rec("n1")), total = 1))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(renamed, s.profile)
        assertNull(s.error)
        assertEquals(listOf(rec("n1")), s.recordings.items)
        assertFalse(s.recordings.isRefreshing)
    }

    @Test
    fun `PF9 blad profilu przy odswiezaniu zostawia profil`() = runTest {
        val vm = loaded()
        val f = ApiFailure.Network
        users.profileResponses.enqueue(ApiResult.Failure(f))
        users.recordingsResponses.enqueue(page(recs(0, 20), total = 45))
        vm.refresh()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertEquals(profile, s.profile)
        assertFalse(s.isLoading)
    }

    @Test
    fun `PF10 refresh w trakcie odswiezania ignorowane`() = runTest {
        val vm = loaded()
        users.profileResponses.enqueueGate()
        users.recordingsResponses.enqueueGate()
        vm.refresh()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()
        assertEquals(2, users.profileCalls.size)
        assertEquals(2, users.recordingsCalls.size)
    }
}
