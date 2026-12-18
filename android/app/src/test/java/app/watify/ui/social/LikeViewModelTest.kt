package app.watify.ui.social

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.ui.common.SocialEffect
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeLikesRepository
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LikeViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun TestScope.vm(likes: FakeLikesRepository, account: FakeAccountRepository = FakeAccountRepository(JAN_IN)) =
        LikeViewModel("t1", likes, account, FakeErrorTranslator()).also { collectAll(it.uiState) }

    private fun known(vararg ids: String) =
        FakeLikesRepository(ids.toSet()).also { it.ensureLoadedResponses.succeed(Unit) }

    @Test
    fun `the heart shows what is liked`() = runTest {
        assertTrue(vm(known("t1")).uiState.value.liked)
        assertFalse(vm(known("t2")).uiState.value.liked)
    }

    @Test
    fun `the heart waits until the liked tracks are known`() = runTest {
        val likes = FakeLikesRepository()
        val loaded = likes.ensureLoadedResponses.enqueueGate()
        val vm = vm(likes)
        assertEquals(1, likes.ensureLoadedCount)
        assertFalse(vm.uiState.value.isEnabled)
        likes.likedIds.value = setOf("t1")
        loaded.complete(ApiResult.Success(Unit))
        assertTrue(vm.uiState.value.isEnabled)
        assertTrue(vm.uiState.value.liked)
    }

    @Test
    fun `a like changes the heart at once`() = runTest {
        val likes = known()
        val gate = likes.setLikedResponses.enqueueGate()
        val vm = vm(likes)
        vm.toggle()
        assertTrue(vm.uiState.value.liked)
        assertFalse(vm.uiState.value.isEnabled)
        vm.toggle()
        assertEquals(listOf("t1" to true), likes.setLikedCalls)
        gate.complete(ApiResult.Success(Unit))
        assertTrue(vm.uiState.value.liked)
        assertTrue(vm.uiState.value.isEnabled)
    }

    @Test
    fun `the mini player's heart follows the current track`() = runTest {
        val likes = known("t2")
        val vm = vm(likes)
        assertFalse(vm.uiState.value.liked)
        vm.setTrack("t2")
        assertTrue(vm.uiState.value.liked)
        vm.toggle()
        assertEquals(listOf("t2" to false), likes.setLikedCalls)
        vm.setTrack("t1")
        assertFalse(vm.uiState.value.liked)
    }

    @Test
    fun `a failed unlike puts the heart back`() = runTest {
        val likes = known("t1")
        val gate = likes.setLikedResponses.enqueueGate()
        val vm = vm(likes)
        vm.toggle()
        assertFalse(vm.uiState.value.liked)
        gate.complete(ApiResult.Failure(ApiFailure.Network))
        assertEquals(listOf("t1" to false), likes.setLikedCalls)
        assertTrue(vm.uiState.value.liked)
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        vm.onErrorShown()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `the count follows a like and an unlike`() = runTest {
        val likes = known("t1")
        val vm = vm(likes)
        assertNull(vm.uiState.value.likes)
        vm.onLikesRead(5)
        assertEquals(5, vm.uiState.value.likes)
        likes.setLikedResponses.succeed(Unit)
        vm.toggle()
        assertEquals(4, vm.uiState.value.likes)
        likes.setLikedResponses.succeed(Unit)
        vm.toggle()
        assertEquals(5, vm.uiState.value.likes)
    }

    @Test
    fun `the count takes the like in at once and takes it out when the request fails`() = runTest {
        val likes = known()
        val gate = likes.setLikedResponses.enqueueGate()
        val vm = vm(likes)
        vm.onLikesRead(7)
        assertEquals(7, vm.uiState.value.likes)
        vm.toggle()
        assertEquals(8, vm.uiState.value.likes)
        gate.complete(ApiResult.Failure(ApiFailure.Network))
        assertFalse(vm.uiState.value.liked)
        assertEquals(7, vm.uiState.value.likes)
    }

    @Test
    fun `a failed unlike gives the count back`() = runTest {
        val likes = known("t1")
        val gate = likes.setLikedResponses.enqueueGate()
        val vm = vm(likes)
        vm.onLikesRead(3)
        vm.toggle()
        assertEquals(2, vm.uiState.value.likes)
        gate.complete(ApiResult.Failure(ApiFailure.Network))
        assertEquals(3, vm.uiState.value.likes)
    }

    @Test
    fun `a count read before the liked tracks are known is not changed by them`() = runTest {
        val likes = FakeLikesRepository()
        val loaded = likes.ensureLoadedResponses.enqueueGate()
        val vm = vm(likes)
        vm.onLikesRead(4)
        assertEquals(4, vm.uiState.value.likes)
        likes.likedIds.value = setOf("t1")
        loaded.complete(ApiResult.Success(Unit))
        assertTrue(vm.uiState.value.liked)
        assertEquals(4, vm.uiState.value.likes)
    }

    @Test
    fun `a new count from the server replaces the old one`() = runTest {
        val likes = known()
        val vm = vm(likes)
        vm.onLikesRead(2)
        likes.setLikedResponses.succeed(Unit)
        vm.toggle()
        assertEquals(3, vm.uiState.value.likes)
        vm.onLikesRead(3)
        assertEquals(3, vm.uiState.value.likes)
    }

    @Test
    fun `the count never goes below zero`() {
        assertEquals(0, adjustedLikes(0, likedWhenRead = true, liked = false))
        assertEquals(1, adjustedLikes(0, likedWhenRead = false, liked = true))
    }

    @Test
    fun `a guest goes to the login screen`() = runTest {
        val likes = FakeLikesRepository()
        val vm = vm(likes, FakeAccountRepository())
        val effects = collectAll(vm.effects)
        vm.toggle()
        assertEquals(listOf<SocialEffect>(SocialEffect.RequireLogin), effects)
        assertTrue(likes.setLikedCalls.isEmpty())
        assertFalse(vm.uiState.value.liked)
    }
}
