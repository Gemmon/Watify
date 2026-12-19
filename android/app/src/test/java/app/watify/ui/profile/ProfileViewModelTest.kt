package app.watify.ui.profile

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.Page
import app.watify.data.account.SessionState
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakePlaylistsRepository
import app.watify.ui.testing.FakeSafetyRepository
import app.watify.ui.testing.FakeUsersRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.playlist
import app.watify.ui.testing.problem
import app.watify.ui.testing.profile
import app.watify.ui.testing.rec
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

/** JAN (u1) looks at the profile of u2. */
class ProfileViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val users = FakeUsersRepository()
    private val playlists = FakePlaylistsRepository()
    private val safety = FakeSafetyRepository()

    private fun TestScope.vm(userId: String = "u2", account: FakeAccountRepository = FakeAccountRepository(JAN_IN)) =
        ProfileViewModel(userId, users, playlists, safety, account, FakeErrorTranslator()).also { collectAll(it.uiState) }

    private val follows get() = users.calls.filter { it.startsWith("setFollowed") }
    private val profileReads get() = users.calls.count { it.startsWith("profile(") }

    @Test
    fun `it shows the user with their tracks and playlists`() = runTest {
        users.profileResponses.succeed(profile())
        users.tracksResponses.succeed(Page(listOf(rec("a"))))
        playlists.ofUserResponses.succeed(Page(listOf(playlist("p1", ownerId = "u2"))))
        val state = vm().uiState.value
        assertFalse(state.isLoading)
        assertEquals("User u2", state.profile?.displayName)
        assertFalse(state.isOwn)
        assertEquals(listOf("a"), state.tracks.items.map { it.id })
        assertEquals(listOf("p1"), state.playlists.items.map { it.id })
    }

    @Test
    fun `a user that does not exist is not an error to try again`() = runTest {
        users.profileResponses.fail(problem(404, "not-found"))
        val state = vm().uiState.value
        assertTrue(state.notFound)
        assertNull(state.error)
    }

    @Test
    fun `a failed profile can be read again`() = runTest {
        users.profileResponses.fail()
        users.profileResponses.succeed(profile())
        val vm = vm()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        vm.retry()
        assertEquals("u2", vm.uiState.value.profile?.id)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `following shows on the profile`() = runTest {
        users.profileResponses.succeed(profile(followers = 3))
        val gate = users.setFollowedResponses.enqueueGate()
        // In case the profile is read again after the change.
        users.profileResponses.succeed(profile(followers = 4, followedByMe = true))
        val vm = vm()
        vm.toggleFollow()
        assertTrue(vm.uiState.value.isBusy)
        vm.toggleFollow()
        assertEquals(listOf("setFollowed(u2,true)"), follows)
        gate.complete(ApiResult.Success(Unit))
        assertEquals(true, vm.uiState.value.profile?.followedByMe)
        assertEquals(4, vm.uiState.value.profile?.followers)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `somebody who is followed is unfollowed`() = runTest {
        users.profileResponses.succeed(profile(followedByMe = true))
        vm().toggleFollow()
        assertEquals(listOf("setFollowed(u2,false)"), follows)
    }

    @Test
    fun `a failed follow changes nothing`() = runTest {
        users.profileResponses.succeed(profile(followers = 3))
        users.setFollowedResponses.fail()
        val vm = vm()
        vm.toggleFollow()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.actionError)
        assertEquals(profile(followers = 3), vm.uiState.value.profile)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `a guest who follows goes to the login screen`() = runTest {
        users.profileResponses.succeed(profile())
        val vm = vm(account = FakeAccountRepository())
        val effects = collectAll(vm.effects)
        vm.toggleFollow()
        assertEquals(listOf<ProfileEffect>(ProfileEffect.RequireLogin), effects)
        assertTrue(follows.isEmpty())
    }

    @Test
    fun `only the own profile has a picture`() = runTest {
        val account = FakeAccountRepository(SessionState.LoggedIn(JAN.copy(avatarUrl = "http://s/av")))
        val own = vm("u1", account)
        assertEquals("http://s/av", own.uiState.value.avatarUrl)
        assertNull(vm("u2", account).uiState.value.avatarUrl)
        account.session.value = SessionState.LoggedIn(JAN.copy(avatarUrl = "http://s/new"))
        assertEquals("http://s/new", own.uiState.value.avatarUrl)
    }

    @Test
    fun `nobody follows or blocks themselves`() = runTest {
        users.profileResponses.succeed(profile("u1"))
        val vm = vm("u1")
        assertTrue(vm.uiState.value.isOwn)
        vm.toggleFollow()
        vm.requestBlock()
        vm.confirmBlock()
        assertTrue(follows.isEmpty())
        assertTrue(safety.calls.isEmpty())
    }

    @Test
    fun `blocking asks first and then leaves the screen`() = runTest {
        users.profileResponses.succeed(profile())
        safety.blockResponses.succeed(Unit)
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.requestBlock()
        assertTrue(vm.uiState.value.confirmBlock)
        vm.cancelBlock()
        assertFalse(vm.uiState.value.confirmBlock)
        assertTrue(safety.calls.isEmpty())
        vm.requestBlock()
        vm.confirmBlock()
        assertEquals(listOf("block(u2)"), safety.calls)
        assertEquals(listOf<ProfileEffect>(ProfileEffect.Blocked), effects)
    }

    @Test
    fun `a failed block stays on the screen`() = runTest {
        users.profileResponses.succeed(profile())
        safety.blockResponses.fail()
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.requestBlock()
        vm.confirmBlock()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.actionError)
        assertFalse(vm.uiState.value.isBusy)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `entering reads once and coming back to the own profile reads again`() = runTest {
        users.profileResponses.succeed(profile(JAN.id, followers = 3))
        users.profileResponses.succeed(profile(JAN.id, followers = 5))
        val vm = vm(JAN.id)
        vm.onResume()
        assertEquals(1, profileReads)
        vm.onResume()
        assertEquals(2, profileReads)
        assertEquals(5, vm.uiState.value.profile?.followers)
    }

    @Test
    fun `a failed refresh keeps the profile`() = runTest {
        users.profileResponses.succeed(profile())
        users.profileResponses.fail()
        val vm = vm()
        vm.refresh()
        assertEquals("u2", vm.uiState.value.profile?.id)
    }
}
