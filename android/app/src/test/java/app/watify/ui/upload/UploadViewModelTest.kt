package app.watify.ui.upload

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.account.SessionState
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.Visibility
import app.watify.data.upload.CoverFinder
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
import app.watify.ui.testing.rec
import app.watify.ui.testing.t
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UploadViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val uploads = FakeUploadsRepository()
    private val tracks = FakeTracksRepository()
    private val audio = PickedFile("content://audio", "My song.mp3", 1000, "audio/mpeg")
    private val cover = PickedFile("content://cover", "cover.png", 1000, "image/png")

    private val found = PickedFile("file:///covers/a.jpeg", "a.jpeg", 1000, "image/jpeg")
    private var covers = CoverFinder { null }

    private fun TestScope.vm(account: FakeAccountRepository = FakeAccountRepository(JAN_IN)) =
        UploadViewModel(uploads, tracks, account, FakeErrorTranslator(), covers).also { collectAll(it.uiState) }

    private fun job(stage: UploadStage) = UploadJob(
        id = "job1",
        form = UploadForm("My song", audio),
        userId = JAN.id,
        stage = stage,
        draft = Draft("t1", PresignedPut("https://storage/x", emptyMap()), expiresAtMillis = 0),
    )

    @Test
    fun `a full form starts an upload`() = runTest {
        val vm = vm()
        vm.onAudioPicked(audio)
        vm.onCoverPicked(cover)
        vm.onTitleChange("Song")
        vm.onDescriptionChange("About it")
        vm.onTagsChange("a, b")
        vm.onVisibilityChange(Visibility.Private)
        vm.submit()
        assertEquals(
            listOf(UploadForm("Song", audio, cover, "About it", listOf("a", "b"), Visibility.Private, publishWhenReady = true)),
            uploads.started,
        )
    }

    @Test
    fun `the file name is suggested only for an empty title`() = runTest {
        val vm = vm()
        vm.onAudioPicked(audio)
        assertEquals("My song", vm.uiState.value.title)
        vm.onTitleChange("Mine")
        vm.onAudioPicked(audio.copy(name = "Other.mp3"))
        assertEquals("Mine", vm.uiState.value.title)
    }

    @Test
    fun `a file that cannot be read is an error`() = runTest {
        val vm = vm()
        vm.onAudioPicked(null)
        assertEquals("The file cannot be read. Pick another one.", vm.uiState.value.audioError)
        vm.onCoverPicked(null)
        assertEquals("The file cannot be read. Pick another one.", vm.uiState.value.coverError)
    }

    @Test
    fun `a removed cover is not sent`() = runTest {
        val vm = vm()
        vm.onAudioPicked(audio)
        vm.onCoverPicked(cover)
        vm.onCoverRemoved()
        vm.submit()
        assertNull(uploads.started.single().cover)
    }

    @Test
    fun `the cover in the file is shown and sent`() = runTest {
        covers = CoverFinder { found }
        val vm = vm()
        vm.onAudioPicked(audio)
        assertEquals(found, vm.uiState.value.shownCover)
        vm.submit()
        assertEquals(found, uploads.started.single().cover)
        assertNull(vm.uiState.value.shownCover)
    }

    @Test
    fun `a picked cover wins over the found one, which is back without it`() = runTest {
        covers = CoverFinder { found }
        val vm = vm()
        vm.onCoverPicked(cover)
        vm.onAudioPicked(audio)
        assertEquals(cover, vm.uiState.value.shownCover)
        vm.onCoverRemoved()
        assertEquals(found, vm.uiState.value.shownCover)
        vm.onCoverRemoved()
        assertNull(vm.uiState.value.shownCover)
        vm.submit()
        assertNull(uploads.started.single().cover)
    }

    @Test
    fun `another file does not keep the cover of the first`() = runTest {
        val first = CompletableDeferred<PickedFile?>()
        covers = CoverFinder { if (it == audio) first.await() else null }
        val vm = vm()
        vm.onAudioPicked(audio)
        vm.onAudioPicked(audio.copy(uri = "content://other"))
        first.complete(found)
        assertNull(vm.uiState.value.shownCover)
        assertFalse(vm.uiState.value.isFindingCover)
    }

    @Test
    fun `the form waits for the search, but not for ever`() = runTest {
        covers = CoverFinder { awaitCancellation() }
        val vm = vm()
        vm.onAudioPicked(audio)
        vm.submit()
        assertTrue(uploads.started.isEmpty())
        advanceTimeBy(UploadViewModel.COVER_SEARCH_MS + 1)
        assertFalse(vm.uiState.value.isFindingCover)
        vm.submit()
        assertNull(uploads.started.single().cover)
    }

    @Test
    fun `an empty form starts nothing`() = runTest {
        val vm = vm()
        vm.submit()
        assertNotNull(vm.uiState.value.audioError)
        assertNotNull(vm.uiState.value.titleError)
        assertTrue(uploads.started.isEmpty())
    }

    @Test
    fun `a wrong file or too many tags start nothing`() = runTest {
        val vm = vm()
        vm.onTitleChange("Song")
        vm.onAudioPicked(audio.copy(mimeType = "application/pdf"))
        vm.submit()
        assertNotNull(vm.uiState.value.audioError)
        vm.onAudioPicked(audio)
        vm.onTagsChange((1..11).joinToString(",") { "tag$it" })
        vm.submit()
        assertNotNull(vm.uiState.value.tagsError)
        assertTrue(uploads.started.isEmpty())
    }

    @Test
    fun `a guest goes to the login screen and the form stays`() = runTest {
        val vm = vm(FakeAccountRepository())
        val effects = collectAll(vm.effects)
        vm.onAudioPicked(audio)
        vm.submit()
        assertEquals(listOf<UploadEffect>(UploadEffect.RequireLogin), effects)
        assertTrue(uploads.started.isEmpty())
        assertEquals(audio, vm.uiState.value.audio)
    }

    @Test
    fun `terms are accepted first and the same form goes on`() = runTest {
        val account = FakeAccountRepository(SessionState.LoggedIn(JAN.copy(termsAccepted = false)))
        val vm = vm(account)
        val effects = collectAll(vm.effects)
        vm.onAudioPicked(audio)
        vm.submit()
        assertEquals(listOf<UploadEffect>(UploadEffect.RequireTerms(null)), effects)
        assertTrue(uploads.started.isEmpty())
        account.session.value = JAN_IN
        vm.submit()
        assertEquals("My song", uploads.started.single().title)
    }

    @Test
    fun `an upload that waits for the terms asks for them`() = runTest {
        uploads.uploads.value = listOf(job(UploadStage.NeedsTerms))
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.onAcceptTerms("job1")
        assertEquals(UploadEffect.RequireTerms("job1"), effects.single())
    }

    @Test
    fun `uploads are shown, repeated and dismissed`() = runTest {
        val vm = vm()
        uploads.uploads.value = listOf(job(UploadStage.Failed))
        assertEquals(listOf("job1"), vm.uiState.value.uploads.map { it.id })
        vm.retry("job1")
        vm.dismiss("job1")
        assertEquals(listOf("retry(job1)", "dismiss(job1)"), uploads.calls.filter { it != "resume" })
    }

    @Test
    fun `a track is published when it is ready, unless the user says no`() = runTest {
        val vm = vm()
        vm.onAudioPicked(audio)
        vm.submit()
        vm.onAudioPicked(audio)
        vm.onPublishWhenReadyChange(false)
        vm.submit()
        assertEquals(listOf(true, false), uploads.started.map { it.publishWhenReady })
        assertTrue(vm.uiState.value.publishWhenReady)
    }

    @Test
    fun `a ready upload is published only by the button`() = runTest {
        uploads.uploads.value = listOf(job(UploadStage.Ready))
        val gate = tracks.publishResponses.enqueueGate()
        val vm = vm()
        val effects = collectAll(vm.effects)
        assertTrue(tracks.publishCalls.isEmpty())
        vm.publish(job(UploadStage.Ready))
        assertEquals(setOf("job1"), vm.uiState.value.publishing)
        vm.publish(job(UploadStage.Ready))
        assertEquals(listOf("t1"), tracks.publishCalls)
        gate.complete(ApiResult.Success(rec("t1").copy(status = TrackStatus.Published)))
        assertEquals(listOf<UploadEffect>(UploadEffect.Published("t1")), effects)
        assertTrue("onPublished(t1)" in uploads.calls)
        assertTrue(vm.uiState.value.publishing.isEmpty())
    }

    @Test
    fun `a failed publishing keeps the upload`() = runTest {
        uploads.uploads.value = listOf(job(UploadStage.Ready))
        tracks.publishResponses.fail()
        val vm = vm()
        val effects = collectAll(vm.effects)
        vm.publish(job(UploadStage.Ready))
        assertEquals(mapOf("job1" to t(ApiFailure.Network)), vm.uiState.value.publishErrors)
        assertFalse("onPublished(t1)" in uploads.calls)
        assertTrue(effects.isEmpty())
    }
}
