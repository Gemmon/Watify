package app.watify.ui.rating

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.ratings.RatingStats
import app.watify.data.recordings.Recording
import app.watify.ui.common.SocialEffect
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeRatingsRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.socialRec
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

/** RT1–RT12 w docs/mobile-spec.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class RatingViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val id = "rec-1"
    private val repo = FakeRatingsRepository()
    private val account = FakeAccountRepository(SessionState.LoggedIn(JAN))

    private fun r(avg: Double?, count: Int, my: Double?): Recording =
        socialRec(id, ratingAverage = avg, ratingCount = count, myRating = my)

    private fun TestScope.create(session: SessionState = SessionState.LoggedIn(JAN)): RatingViewModel {
        account.session.value = session
        val vm = RatingViewModel(id, repo, account, FakeErrorTranslator())
        advanceUntilIdle()
        return vm
    }

    /** Stan po RT2. */
    private fun TestScope.loggedInWithRecording(): RatingViewModel {
        val vm = create()
        vm.onRecording(r(4.25, 4, 3.5))
        advanceUntilIdle()
        return vm
    }

    @Test
    fun `RT1 utworzenie VM stan domyslny bez wywolan`() = runTest {
        val vm = create()
        val s = vm.uiState.value
        assertNull(s.average)
        assertEquals(0, s.count)
        assertNull(s.myRating)
        assertFalse(s.isSaving)
        assertNull(s.error)
        assertTrue(repo.rateCalls.isEmpty())
        assertTrue(repo.topCalls.isEmpty())
    }

    @Test
    fun `RT2 zalogowany onRecording ustawia srednia liczbe i wlasna ocene`() = runTest {
        val vm = loggedInWithRecording()
        val s = vm.uiState.value
        assertEquals(4.25, s.average!!, 0.0)
        assertEquals(4, s.count)
        assertEquals(3.5, s.myRating!!, 0.0)
        assertFalse(s.isGuest)
    }

    @Test
    fun `RT3 gosc onRecording bez wlasnej oceny i isGuest`() = runTest {
        val vm = create(SessionState.Guest)
        vm.onRecording(r(4.25, 4, 3.5))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(4.25, s.average!!, 0.0)
        assertEquals(4, s.count)
        assertNull(s.myRating)
        assertTrue(s.isGuest)
    }

    @Test
    fun `RT4 gosc rate daje RequireLogin bez wywolania`() = runTest {
        val vm = create(SessionState.Guest)
        vm.onRecording(r(4.25, 4, null))
        advanceUntilIdle()
        val effects = collectAll(vm.effects)
        val before = vm.uiState.value
        vm.rate(4.0)
        advanceUntilIdle()
        assertEquals(listOf(SocialEffect.RequireLogin), effects)
        assertTrue(repo.rateCalls.isEmpty())
        assertEquals(before, vm.uiState.value)
    }

    @Test
    fun `RT5 Loading rate bez efektu i wywolania`() = runTest {
        val vm = create(SessionState.Loading)
        vm.onRecording(r(4.25, 4, null))
        advanceUntilIdle()
        val effects = collectAll(vm.effects)
        vm.rate(4.0)
        advanceUntilIdle()
        assertTrue(effects.isEmpty())
        assertTrue(repo.rateCalls.isEmpty())
    }

    @Test
    fun `RT6 zalogowany rate zapisuje ocene`() = runTest {
        val vm = loggedInWithRecording()
        val gate = repo.rateResponses.enqueueGate()
        vm.rate(4.5)
        advanceUntilIdle()
        var s = vm.uiState.value
        assertTrue(s.isSaving)
        assertNull(s.error)
        assertEquals(listOf(id to 4.5), repo.rateCalls)

        gate.complete(ApiResult.Success(RatingStats(myRating = 4.5, ratingAverage = 4.3, ratingCount = 5)))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(4.5, s.myRating!!, 0.0)
        assertEquals(4.3, s.average!!, 0.0)
        assertEquals(5, s.count)
        assertFalse(s.isSaving)
        assertNull(s.error)
    }

    @Test
    fun `RT7 porazka rate ustawia blad bez zmiany danych`() = runTest {
        val vm = loggedInWithRecording()
        val f = ApiFailure.Http(500, null)
        repo.rateResponses.enqueue(ApiResult.Failure(f))
        vm.rate(1.0)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isSaving)
        assertEquals(4.25, s.average!!, 0.0)
        assertEquals(4, s.count)
        assertEquals(3.5, s.myRating!!, 0.0)
    }

    @Test
    fun `RT8 rate w trakcie zapisu ignorowane`() = runTest {
        val vm = loggedInWithRecording()
        repo.rateResponses.enqueueGate()
        vm.rate(4.5)
        advanceUntilIdle()
        vm.rate(3.0)
        advanceUntilIdle()
        assertEquals(listOf(id to 4.5), repo.rateCalls)
        assertTrue(vm.uiState.value.isSaving)
    }

    @Test
    fun `RT9 wartosc spoza RATING_VALUES ignorowana u zalogowanego`() = runTest {
        val vm = loggedInWithRecording()
        val effects = collectAll(vm.effects)
        val before = vm.uiState.value
        for (v in listOf(0.0, 0.3, 5.5, Double.NaN)) {
            vm.rate(v)
            advanceUntilIdle()
        }
        assertTrue(repo.rateCalls.isEmpty())
        assertTrue(effects.isEmpty())
        assertEquals(before, vm.uiState.value)
    }

    @Test
    fun `RT9 wartosc spoza RATING_VALUES u goscia bez efektu`() = runTest {
        val vm = create(SessionState.Guest)
        val effects = collectAll(vm.effects)
        for (v in listOf(0.0, 0.3, 5.5, Double.NaN)) {
            vm.rate(v)
            advanceUntilIdle()
        }
        assertTrue(repo.rateCalls.isEmpty())
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `RT10 kolejne rate po bledzie czysci blad od poczatku zapisu`() = runTest {
        val vm = loggedInWithRecording()
        repo.rateResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.rate(1.0)
        advanceUntilIdle()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)

        repo.rateResponses.enqueueGate()
        vm.rate(3.0)
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.isSaving)
        assertEquals(listOf(id to 1.0, id to 3.0), repo.rateCalls)
    }

    @Test
    fun `RT11 nowe dane nagrania po zapisie zastepuja stan`() = runTest {
        val vm = loggedInWithRecording()
        repo.rateResponses.enqueue(ApiResult.Success(RatingStats(4.5, 4.3, 5)))
        vm.rate(4.5)
        advanceUntilIdle()

        vm.onRecording(r(2.0, 1, null))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(2.0, s.average!!, 0.0)
        assertEquals(1, s.count)
        assertNull(s.myRating)
        assertNull(s.error)
    }

    @Test
    fun `RT11 nowe dane nagrania czyszcza blad`() = runTest {
        val vm = loggedInWithRecording()
        repo.rateResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        vm.rate(4.5)
        advanceUntilIdle()
        vm.onRecording(r(2.0, 1, null))
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertEquals(2.0, vm.uiState.value.average!!, 0.0)
    }

    @Test
    fun `RT12 wylogowanie czysci wlasna ocene`() = runTest {
        val vm = loggedInWithRecording()
        account.session.value = SessionState.Guest
        advanceUntilIdle()
        val s = vm.uiState.value
        assertNull(s.myRating)
        assertTrue(s.isGuest)
        assertEquals(4.25, s.average!!, 0.0)
        assertEquals(4, s.count)
    }

    // --- Rozstrzygnięcia arbitrażu ---

    @Test
    fun `RT13 nowe dane w trakcie zapisu a potem sukces`() = runTest {
        val vm = loggedInWithRecording()
        val gate = repo.rateResponses.enqueueGate()
        vm.rate(4.5)
        advanceUntilIdle()

        vm.onRecording(r(2.0, 1, null))
        advanceUntilIdle()
        var s = vm.uiState.value
        assertEquals(2.0, s.average!!, 0.0)
        assertEquals(1, s.count)
        assertNull(s.myRating)
        assertTrue(s.isSaving)

        gate.complete(ApiResult.Success(RatingStats(myRating = 4.5, ratingAverage = 4.3, ratingCount = 5)))
        advanceUntilIdle()
        s = vm.uiState.value
        assertEquals(4.5, s.myRating!!, 0.0)
        assertEquals(4.3, s.average!!, 0.0)
        assertEquals(5, s.count)
        assertFalse(s.isSaving)
    }

    @Test
    fun `RT13 nowe dane w trakcie zapisu a potem porazka`() = runTest {
        val vm = loggedInWithRecording()
        val gate = repo.rateResponses.enqueueGate()
        vm.rate(4.5)
        advanceUntilIdle()

        vm.onRecording(r(2.0, 1, null))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSaving)

        val f = ApiFailure.Network
        gate.complete(ApiResult.Failure(f))
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(t(f), s.error)
        assertFalse(s.isSaving)
        // RT7: dane bez zmian względem stanu z nowego nagrania
        assertEquals(2.0, s.average!!, 0.0)
        assertEquals(1, s.count)
        assertNull(s.myRating)
    }
}
