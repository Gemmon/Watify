package app.watify.ui.track

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackDetails
import app.watify.data.tracks.TrackEditingRepository
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.Visibility
import app.watify.data.upload.UploadContent
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.Responses
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class FakeTrackEditing : TrackEditingRepository {
    val calls = mutableListOf<String>()
    val details = mutableListOf<TrackDetails>()
    val updateResponses = Responses<ApiResult<Track>>()
    val coverResponses = Responses<ApiResult<Track>>()
    val removeCoverResponses = Responses<ApiResult<Unit>>()
    val deleteResponses = Responses<ApiResult<Unit>>()

    override suspend fun updateDetails(id: String, details: TrackDetails): ApiResult<Track> {
        calls += "update($id)"
        this.details += details
        return updateResponses.next()
    }

    override suspend fun replaceCover(id: String, image: UploadContent): ApiResult<Track> {
        calls += "cover($id,${image.contentType})"
        return coverResponses.next()
    }

    override suspend fun removeCover(id: String): ApiResult<Unit> {
        calls += "removeCover($id)"
        return removeCoverResponses.next()
    }

    override suspend fun delete(id: String): ApiResult<Unit> {
        calls += "delete($id)"
        return deleteResponses.next()
    }
}

class TrackEditViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val editing = FakeTrackEditing()
    private val tracks = FakeTracksRepository()
    private val changed = mutableListOf<Track>()
    private val track = rec("t1", title = "Night tram").copy(
        description = "Late",
        tags = listOf("synth", "night"),
        status = TrackStatus.Published,
        coverSmallUrl = "https://cdn/cover",
    )

    private fun TestScope.vm(shown: Track = track) =
        TrackEditViewModel(editing, tracks, FakeErrorTranslator(), coverPollMillis = 10) { changed += it }.also {
            collectAll(it.uiState)
            it.onTrack(shown)
        }

    private fun image(type: String = "image/png", length: Long = 100) =
        UploadContent(type, length) { "x".byteInputStream() }

    @Test
    fun `the editor starts from the track and saves what was typed`() = runTest {
        val saved = track.copy(title = "Day tram", description = null, tags = listOf("synth"), visibility = Visibility.Private)
        editing.updateResponses.succeed(saved)
        val vm = vm()
        vm.open()
        assertEquals("Night tram", vm.uiState.value.title)
        assertEquals("synth, night", vm.uiState.value.tags)
        vm.onTitleChange("  Day tram ")
        vm.onDescriptionChange("   ")
        vm.onTagsChange("synth, , synth")
        vm.onVisibilityChange(Visibility.Private)
        vm.save()
        assertEquals(listOf(TrackDetails("Day tram", null, listOf("synth"), Visibility.Private)), editing.details)
        assertFalse(vm.uiState.value.isOpen)
        assertEquals(listOf(saved), changed)
    }

    @Test
    fun `an empty title is not sent`() = runTest {
        val vm = vm()
        vm.open()
        vm.onTitleChange("  ")
        vm.save()
        assertEquals("Enter a title.", vm.uiState.value.titleError)
        assertTrue(editing.calls.isEmpty())
    }

    @Test
    fun `a failed save keeps the sheet open and says why`() = runTest {
        editing.updateResponses.fail()
        val vm = vm()
        vm.open()
        vm.save()
        val state = vm.uiState.value
        assertTrue(state.isOpen)
        assertFalse(state.isBusy)
        assertEquals(t(ApiFailure.Network), state.error)
    }

    @Test
    fun `a picked cover waits for Save, then is sent and watched until it is resized`() = runTest {
        editing.updateResponses.succeed(track)
        editing.coverResponses.succeed(track.copy(isCoverProcessing = true))
        tracks.getResponses.succeed(track.copy(isCoverProcessing = true))
        tracks.getResponses.succeed(track.copy(isCoverProcessing = false, coverSmallUrl = "https://cdn/new"))
        val vm = vm()
        vm.open()
        vm.setCover(image(), preview = "content://picked")
        assertTrue(vm.uiState.value.coverChange is CoverChange.Replace)
        assertTrue(editing.calls.isEmpty())
        vm.save()
        advanceUntilIdle()
        assertEquals(listOf("update(t1)", "cover(t1,image/png)"), editing.calls)
        assertEquals(listOf("t1", "t1"), tracks.getCalls)
        assertFalse(vm.uiState.value.isOpen)
        assertNull(vm.uiState.value.coverChange)
        assertFalse(vm.uiState.value.isCoverProcessing)
        assertEquals("https://cdn/new", changed.last().coverSmallUrl)
    }

    @Test
    fun `Cancel drops a picked or removed cover`() = runTest {
        val vm = vm()
        vm.open()
        vm.setCover(image())
        vm.close()
        assertNull(vm.uiState.value.coverChange)
        vm.open()
        vm.removeCover()
        assertEquals(CoverChange.Remove, vm.uiState.value.coverChange)
        vm.keepCover()
        assertNull(vm.uiState.value.coverChange)
        vm.removeCover()
        vm.close()
        vm.open()
        assertNull(vm.uiState.value.coverChange)
        assertTrue(editing.calls.isEmpty())
    }

    @Test
    fun `a file that is not a small image is refused before anything is kept`() = runTest {
        val vm = vm()
        vm.setCover(image(type = "image/gif"))
        assertEquals("Pick a JPEG, PNG or WebP image.", vm.uiState.value.error)
        vm.setCover(image(length = 11L * 1024 * 1024))
        assertEquals("The image is larger than 10 MB.", vm.uiState.value.error)
        vm.setCover(null)
        assertEquals("That file could not be read.", vm.uiState.value.error)
        assertNull(vm.uiState.value.coverChange)
    }

    @Test
    fun `a removed cover goes with Save, after the details, and the track is read again`() = runTest {
        editing.updateResponses.succeed(track)
        editing.removeCoverResponses.succeed(Unit)
        tracks.getResponses.succeed(track.copy(coverSmallUrl = null))
        val vm = vm()
        vm.open()
        vm.removeCover()
        vm.save()
        assertEquals(listOf("update(t1)", "removeCover(t1)"), editing.calls)
        assertNull(changed.last().coverSmallUrl)
        assertFalse(vm.uiState.value.isOpen)
    }

    @Test
    fun `a refused cover keeps the sheet open with the saved details`() = runTest {
        val renamed = track.copy(title = "Day tram")
        editing.updateResponses.succeed(renamed)
        editing.coverResponses.fail()
        val vm = vm()
        vm.open()
        vm.onTitleChange("Day tram")
        vm.setCover(image())
        vm.save()
        assertTrue(vm.uiState.value.isOpen)
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertEquals(renamed, changed.single())
    }

    @Test
    fun `deleting asks first and then closes the screen`() = runTest {
        editing.deleteResponses.succeed(Unit)
        val vm = vm()
        vm.confirmDelete()
        assertTrue(editing.calls.isEmpty())
        vm.requestDelete()
        vm.confirmDelete()
        assertEquals(listOf("delete(t1)"), editing.calls)
        assertEquals(TrackEditEffect.Deleted, vm.effects.first())
    }

    @Test
    fun `a failed delete says why and keeps the track`() = runTest {
        editing.deleteResponses.fail()
        val vm = vm()
        vm.requestDelete()
        vm.confirmDelete()
        assertFalse(vm.uiState.value.isBusy)
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        vm.dismissError()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `what the owner may do follows the status`() = runTest {
        val processing = vm(track.copy(status = TrackStatus.Processing)).uiState.value
        assertTrue(processing.canEdit)
        assertFalse(processing.canChangeCover)
        assertFalse(processing.canDelete)
        val failed = vm(track.copy(status = TrackStatus.Failed)).uiState.value
        assertFalse(failed.canChangeCover)
        assertTrue(failed.canDelete)
        val removed = vm(track.copy(status = TrackStatus.Removed)).uiState.value
        assertFalse(removed.canEdit)
        assertFalse(removed.canDelete)
    }
}
