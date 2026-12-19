package app.watify.ui.upload

import app.watify.R
import app.watify.core.ApiFailure
import app.watify.data.Page
import app.watify.data.account.SessionState
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.data.upload.Draft
import app.watify.data.upload.PickedFile
import app.watify.data.upload.PresignedPut
import app.watify.data.upload.UploadForm
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadStage
import app.watify.ui.testing.FakeAccountRepository
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.FakeUploadsRepository
import app.watify.ui.testing.JAN
import app.watify.ui.testing.JAN_IN
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.problem
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import app.watify.ui.track.FakeTrackEditing
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MyUploadsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val tracks = FakeTracksRepository()
    private val editing = FakeTrackEditing()
    private val uploads = FakeUploadsRepository()

    private fun TestScope.vm(account: FakeAccountRepository = FakeAccountRepository(JAN_IN)) =
        MyUploadsViewModel(account, tracks, editing, uploads, FakeErrorTranslator()).also { collectAll(it.uiState) }

    private fun track(id: String, status: TrackStatus): Track = rec(id, ownerId = JAN.id).copy(status = status)

    private fun job(stage: UploadStage, trackId: String? = "a", id: String = "job1") = UploadJob(
        id = id,
        form = UploadForm("My song", PickedFile("content://audio", "My song.mp3", 1000, "audio/mpeg")),
        userId = JAN.id,
        stage = stage,
        draft = trackId?.let { Draft(it, PresignedPut("https://storage/x", emptyMap()), expiresAtMillis = 0) },
    )

    private val MyUploadsViewModel.statuses get() = uiState.value.list.items.associate { it.id to it.status }

    @Test
    fun `it lists the tracks of any device page by page`() = runTest {
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Draft)), "c1"))
        tracks.mineResponses.succeed(Page(listOf(track("b", TrackStatus.Removed))))
        val vm = vm()
        vm.loadMore()
        assertEquals(listOf(null, "c1"), tracks.mineCalls)
        assertEquals(mapOf("a" to TrackStatus.Draft, "b" to TrackStatus.Removed), vm.statuses)
    }

    @Test
    fun `a guest has no list`() = runTest {
        val vm = vm(FakeAccountRepository(SessionState.Guest))
        vm.refresh()
        assertTrue(vm.uiState.value.isGuest)
        assertTrue(tracks.mineCalls.isEmpty())
    }

    @Test
    fun `uploads of this device that the list lacks are shown beside it`() = runTest {
        uploads.uploads.value = listOf(
            job(UploadStage.Sending, "a", "listed"),
            job(UploadStage.Waiting, null, "no draft"),
            job(UploadStage.Failed, "z", "newer"),
            job(UploadStage.Published, "y", "done"),
        )
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Draft))))
        val state = vm().uiState.value
        assertEquals(listOf("no draft", "newer"), state.unlisted.map { it.id })
        assertEquals("listed", state.jobOf(state.list.items.single())?.id)
    }

    @Test
    fun `a new draft of this device reads the list again`() = runTest {
        tracks.mineResponses.succeed(Page(emptyList()))
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Draft))))
        uploads.uploads.value = listOf(job(UploadStage.Waiting, null))
        val vm = vm()
        uploads.uploads.value = listOf(job(UploadStage.Sending))
        assertEquals(setOf("a"), vm.statuses.keys)
        uploads.uploads.value = listOf(job(UploadStage.Sending).copy(percent = 50))
        assertEquals(2, tracks.mineCalls.size)
    }

    @Test
    fun `a track that is processed is read until it settles`() = runTest {
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Processing), track("b", TrackStatus.Draft))))
        tracks.getResponses.succeed(track("a", TrackStatus.Processing))
        tracks.getResponses.fail()
        tracks.getResponses.succeed(track("a", TrackStatus.Ready))
        val vm = vm()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) { vm.pollPending() }
        runCurrent()
        assertTrue(tracks.getCalls.isEmpty())
        advanceTimeBy(60_000)
        assertEquals(listOf("a", "a", "a"), tracks.getCalls)
        assertEquals(TrackStatus.Ready, vm.statuses["a"])
    }

    @Test
    fun `publishing replaces the track and forgets the upload`() = runTest {
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Ready))))
        tracks.publishResponses.succeed(track("a", TrackStatus.Published))
        val vm = vm()
        vm.publish(vm.uiState.value.list.items.single())
        assertEquals(listOf("a"), tracks.publishCalls)
        assertEquals(listOf("onPublished(a)"), uploads.calls)
        assertEquals(TrackStatus.Published, vm.statuses["a"])
        assertTrue(vm.uiState.value.busy.isEmpty())
    }

    @Test
    fun `a failed publish says why at the track`() = runTest {
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Ready))))
        tracks.publishResponses.fail()
        val vm = vm()
        vm.publish(vm.uiState.value.list.items.single())
        assertEquals(mapOf("a" to t(ApiFailure.Network)), vm.uiState.value.errors)
        assertEquals(TrackStatus.Ready, vm.statuses["a"])
    }

    @Test
    fun `discarding asks first, then stops the upload and deletes the draft`() = runTest {
        uploads.uploads.value = listOf(job(UploadStage.Sending))
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Draft))))
        editing.deleteResponses.succeed(Unit)
        val vm = vm()
        val draft = vm.uiState.value.list.items.single()
        vm.requestDiscard(draft)
        vm.cancelDiscard()
        vm.confirmDiscard()
        assertTrue(editing.calls.isEmpty())
        vm.requestDiscard(draft)
        vm.confirmDiscard()
        assertEquals(listOf("dismiss(job1)"), uploads.calls)
        assertEquals(listOf("delete(a)"), editing.calls)
        assertTrue(vm.statuses.isEmpty())
        assertNull(vm.uiState.value.confirmDiscard)
    }

    @Test
    fun `a draft that is already gone leaves the list, and one the server keeps stays`() = runTest {
        tracks.mineResponses.succeed(Page(listOf(track("a", TrackStatus.Draft), track("b", TrackStatus.Draft))))
        editing.deleteResponses.fail(problem(404, "not-found"))
        editing.deleteResponses.fail(problem(409, "track-state"))
        val vm = vm()
        vm.uiState.value.list.items.forEach {
            vm.requestDiscard(it)
            vm.confirmDiscard()
        }
        assertEquals(setOf("b"), vm.statuses.keys)
        assertEquals(setOf("b"), vm.uiState.value.errors.keys)
    }

    @Test
    fun `the reason is the server's where it gave one`() {
        assertNull(uploadReason(track("a", TrackStatus.Published)))
        assertEquals(R.string.upload_too_long, uploadReason(track("a", TrackStatus.Rejected).copy(statusReason = "too_long")))
        assertEquals(R.string.uploads_duplicate, uploadReason(track("a", TrackStatus.HeldForReview).copy(statusReason = "duplicate")))
        assertEquals(R.string.upload_held, uploadReason(track("a", TrackStatus.HeldForReview)))
        assertEquals(R.string.upload_removed, uploadReason(track("a", TrackStatus.Removed).copy(statusReason = "removed_by_moderator")))
    }
}
