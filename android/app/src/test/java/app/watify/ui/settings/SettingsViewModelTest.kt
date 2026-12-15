package app.watify.ui.settings

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.profile.MAX_AVATAR_BYTES
import app.watify.data.profile.OwnProfile
import app.watify.data.profile.ProfileRepository
import app.watify.data.upload.UploadContent
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.Responses
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import java.io.ByteArrayInputStream
import java.io.OutputStream
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class RecordingProfileRepository : ProfileRepository {
    val calls = mutableListOf<String>()
    val getResponses = Responses<ApiResult<OwnProfile>>()
    val changeResponses = Responses<ApiResult<OwnProfile>>()
    val unitResponses = Responses<ApiResult<Unit>>()

    override suspend fun get(): ApiResult<OwnProfile> {
        calls += "get"
        return getResponses.next()
    }

    override suspend fun update(from: OwnProfile, displayName: String, bio: String): ApiResult<OwnProfile> {
        calls += "update(${from.displayName},$displayName,$bio)"
        return changeResponses.next()
    }

    override suspend fun setAvatar(image: UploadContent): ApiResult<OwnProfile> {
        calls += "setAvatar"
        return changeResponses.next()
    }

    override suspend fun clearAvatar(): ApiResult<OwnProfile> {
        calls += "clearAvatar"
        return changeResponses.next()
    }

    override suspend fun requestEmailChange(newEmail: String, password: String): ApiResult<Unit> {
        calls += "email($newEmail,$password)"
        return unitResponses.next()
    }

    override suspend fun changePassword(current: String, new: String): ApiResult<Unit> {
        calls += "password($current,$new)"
        return unitResponses.next()
    }

    override suspend fun export(to: OutputStream): ApiResult<Unit> {
        calls += "export"
        return unitResponses.next()
    }

    override suspend fun deleteAccount(password: String): ApiResult<Unit> {
        calls += "delete($password)"
        return unitResponses.next()
    }
}

class SettingsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val repository = RecordingProfileRepository()
    private val jan = OwnProfile("u1", "jan@example.com", "Jan", "Hello", null, hasPassword = true, uploadBanned = false)

    private fun TestScope.vm(): SettingsViewModel {
        repository.getResponses.succeed(jan)
        return SettingsViewModel(repository, FakeErrorTranslator()).also {
            collectAll(it.uiState)
            // The screen may have to ask for the profile, or the view model does it by itself.
            if ("get" !in repository.calls) it.load()
        }
    }

    private val changes get() = repository.calls.filter { it != "get" }

    @Test
    fun `the form starts with the profile`() = runTest {
        val state = vm().uiState.value
        assertEquals(jan, state.profile)
        assertEquals("Jan", state.displayName)
        assertEquals("Hello", state.bio)
    }

    @Test
    fun `saving sends the form and shows the new profile`() = runTest {
        repository.changeResponses.succeed(jan.copy(displayName = "Janek", bio = null))
        val vm = vm()
        vm.onDisplayNameChange("Janek")
        vm.onBioChange("")
        vm.saveProfile()
        assertEquals(listOf("update(Jan,Janek,)"), changes)
        assertEquals("Janek", vm.uiState.value.profile?.displayName)
        assertNotNull(vm.uiState.value.profileStatus.done)
        assertFalse(vm.uiState.value.profileStatus.isBusy)
    }

    @Test
    fun `a wrong name or a too long bio is not sent`() = runTest {
        val vm = vm()
        vm.onDisplayNameChange("x".repeat(51))
        vm.saveProfile()
        assertNotNull(vm.uiState.value.profileStatus.error)
        vm.onDisplayNameChange("Jan")
        vm.onBioChange("x".repeat(BIO_MAX + 1))
        vm.saveProfile()
        assertTrue(changes.none { it.contains("x".repeat(51)) })
    }

    @Test
    fun `an avatar that cannot be read or is too big is not sent`() = runTest {
        val vm = vm()
        vm.setAvatar(null)
        assertNotNull(vm.uiState.value.avatarStatus.error)
        vm.setAvatar(UploadContent("image/png", MAX_AVATAR_BYTES + 1) { ByteArrayInputStream(ByteArray(0)) })
        assertNotNull(vm.uiState.value.avatarStatus.error)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun `a new password follows the rules`() = runTest {
        repository.unitResponses.succeed(Unit)
        val vm = vm()
        vm.onCurrentPasswordChange("Old1!")
        vm.onNewPasswordChange("weak")
        vm.changePassword()
        assertNotNull(vm.uiState.value.passwordStatus.error)
        assertTrue(changes.isEmpty())
        vm.onNewPasswordChange("Abcdefg1!")
        vm.changePassword()
        assertEquals(listOf("password(Old1!,Abcdefg1!)"), changes)
        assertNull(vm.uiState.value.passwordStatus.error)
        assertNotNull(vm.uiState.value.passwordStatus.done)
    }

    @Test
    fun `a new email needs an address and the password`() = runTest {
        val vm = vm()
        vm.onNewEmailChange("jan")
        vm.onEmailPasswordChange("pw")
        vm.changeEmail()
        assertNotNull(vm.uiState.value.emailStatus.error)
        assertTrue(changes.isEmpty())
        vm.onNewEmailChange("new@example.com")
        vm.changeEmail()
        assertEquals(listOf("email(new@example.com,pw)"), changes)
    }

    @Test
    fun `deleting the account needs the password and a confirmation`() = runTest {
        val vm = vm()
        vm.requestDelete()
        vm.confirmDelete()
        assertTrue("no password yet", changes.isEmpty())
        vm.cancelDelete()
        vm.onDeletePasswordChange("pw")
        vm.requestDelete()
        assertTrue(vm.uiState.value.confirmDelete)
        assertTrue("not confirmed yet", changes.isEmpty())
        vm.confirmDelete()
        assertEquals(listOf("delete(pw)"), changes)
    }

    @Test
    fun `a failed deletion is shown`() = runTest {
        repository.unitResponses.fail()
        val vm = vm()
        vm.onDeletePasswordChange("pw")
        vm.requestDelete()
        vm.confirmDelete()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.deleteStatus.error)
        assertFalse(vm.uiState.value.deleteStatus.isBusy)
    }
}
