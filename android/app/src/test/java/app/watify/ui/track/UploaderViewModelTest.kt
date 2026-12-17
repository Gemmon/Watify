package app.watify.ui.track

import app.watify.core.ApiFailure
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeSafetyRepository
import app.watify.ui.testing.FakeUsersRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.profile
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The uploader u2 of the track on screen. */
class UploaderViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val users = FakeUsersRepository()
    private val safety = FakeSafetyRepository()

    private fun TestScope.vm() =
        UploaderViewModel("u2", users, safety, FakeErrorTranslator()).also { collectAll(it.uiState) }

    @Test
    fun `it follows and unfollows the uploader`() = runTest {
        users.profileResponses.succeed(profile(followers = 3))
        users.setFollowedResponses.succeed(Unit)
        users.setFollowedResponses.succeed(Unit)
        val vm = vm()
        vm.toggleFollow()
        val followed = vm.uiState.value.profile!!
        assertTrue(followed.followedByMe)
        assertEquals(4, followed.followers)
        vm.toggleFollow()
        assertFalse(vm.uiState.value.profile!!.followedByMe)
        assertEquals(listOf("profile(u2)", "setFollowed(u2,true)", "setFollowed(u2,false)"), users.calls)
    }

    @Test
    fun `a failed follow keeps the state and says why`() = runTest {
        users.profileResponses.succeed(profile())
        users.setFollowedResponses.fail()
        val vm = vm()
        vm.toggleFollow()
        val state = vm.uiState.value
        assertFalse(state.profile!!.followedByMe)
        assertFalse(state.isBusy)
        assertEquals(t(ApiFailure.Network), state.error)
        vm.dismissError()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `following waits for the profile`() = runTest {
        users.profileResponses.fail()
        val vm = vm()
        vm.toggleFollow()
        assertEquals(listOf("profile(u2)"), users.calls)
    }

    @Test
    fun `blocking asks first and then closes the screen`() = runTest {
        users.profileResponses.succeed(profile())
        safety.blockResponses.succeed(Unit)
        val vm = vm()
        vm.confirmBlock()
        assertTrue(safety.calls.isEmpty())
        vm.requestBlock()
        assertTrue(vm.uiState.value.confirmBlock)
        vm.confirmBlock()
        assertEquals(listOf("block(u2)"), safety.calls)
        assertEquals(UploaderEffect.Blocked, vm.effects.first())
    }

    @Test
    fun `a cancelled block sends nothing`() = runTest {
        users.profileResponses.succeed(profile())
        val vm = vm()
        vm.requestBlock()
        vm.cancelBlock()
        assertFalse(vm.uiState.value.confirmBlock)
        assertTrue(safety.calls.isEmpty())
    }
}
