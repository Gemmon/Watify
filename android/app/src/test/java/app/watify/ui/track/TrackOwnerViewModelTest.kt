package app.watify.ui.track

import app.watify.core.ApiFailure
import app.watify.data.tracks.Change
import app.watify.data.tracks.Corrections
import app.watify.data.tracks.GenreInfo
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.fail
import app.watify.ui.testing.rec
import app.watify.ui.testing.succeed
import app.watify.ui.testing.t
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TrackOwnerViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()
    private val tracks = FakeTracksRepository()
    private val changed = mutableListOf<Track>()
    private val track = rec("t1").copy(genre = "Electronic", style = "House", bpm = 120.0)

    private fun TestScope.vm(track: Track = this@TrackOwnerViewModelTest.track): TrackOwnerViewModel {
        tracks.genresResponses.succeed(
            listOf(GenreInfo("Electronic", 5, listOf("House", "Techno")), GenreInfo("Rock", 2, listOf("Punk"))),
        )
        return TrackOwnerViewModel(tracks, FakeErrorTranslator()) { changed += it }.also {
            collectAll(it.uiState)
            it.onTrack(track)
        }
    }

    @Test
    fun `a ready track is published only by the button`() = runTest {
        val published = track.copy(status = TrackStatus.Published)
        tracks.publishResponses.succeed(published)
        val vm = vm(track.copy(status = TrackStatus.Ready))
        assertTrue(tracks.publishCalls.isEmpty())
        vm.publish()
        assertEquals(listOf("t1"), tracks.publishCalls)
        assertEquals(listOf(published), changed)
    }

    @Test
    fun `a failed publishing is shown`() = runTest {
        tracks.publishResponses.fail()
        val vm = vm(track.copy(status = TrackStatus.Ready))
        vm.publish()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertFalse(vm.uiState.value.isBusy)
        assertTrue(changed.isEmpty())
    }

    @Test
    fun `a second tap does not publish twice`() = runTest {
        val vm = vm(track.copy(status = TrackStatus.Ready))
        vm.publish()
        assertTrue(vm.uiState.value.isBusy)
        vm.publish()
        assertEquals(1, tracks.publishCalls.size)
    }

    @Test
    fun `only the changed field is sent`() = runTest {
        val corrected = track.copy(bpm = 130.0, isCorrected = true)
        tracks.correctResponses.succeed(corrected)
        val vm = vm()
        vm.startEdit()
        assertEquals("Electronic", vm.uiState.value.genre)
        assertEquals("House", vm.uiState.value.style)
        vm.onBpmChange("130")
        vm.save()
        assertEquals(listOf("t1" to Corrections(bpm = Change(130.0))), tracks.correctCalls)
        assertEquals(listOf(corrected), changed)
        assertEquals("130", vm.uiState.value.bpm)
    }

    @Test
    fun `saving without a change sends no correction`() = runTest {
        // An analysed tempo can have more digits than the form shows.
        val vm = vm(track.copy(bpm = 127.9637))
        vm.startEdit()
        vm.save()
        assertTrue(tracks.correctCalls.isEmpty())
    }

    @Test
    fun `another genre drops the style`() = runTest {
        val vm = vm()
        vm.startEdit()
        vm.onGenreChange("Rock")
        assertEquals("", vm.uiState.value.style)
        vm.save()
        assertEquals(Corrections(genre = Change("Rock"), style = Change(null)), tracks.correctCalls.single().second)
    }

    @Test
    fun `an empty tempo clears the correction`() = runTest {
        val vm = vm()
        vm.startEdit()
        vm.onBpmChange("")
        vm.save()
        assertEquals(Corrections(bpm = Change(null)), tracks.correctCalls.single().second)
    }

    @Test
    fun `a tempo outside 1 to 400 is not sent`() = runTest {
        val vm = vm()
        vm.startEdit()
        for (text in listOf("0", "0.9", "400.5", "401", "-5", "fast", "NaN")) {
            vm.onBpmChange(text)
            vm.save()
            assertEquals(text, "Enter a tempo from 1 to 400 BPM.", vm.uiState.value.bpmError)
        }
        assertTrue(tracks.correctCalls.isEmpty())
        assertEquals("NaN", vm.uiState.value.bpm)
    }

    @Test
    fun `a tempo of 1 and of 400 is sent`() = runTest {
        for (text in listOf("1", "400")) {
            val vm = vm()
            vm.startEdit()
            vm.onBpmChange(text)
            vm.save()
            assertEquals(Corrections(bpm = Change(text.toDouble())), tracks.correctCalls.last().second)
        }
    }

    @Test
    fun `a failed save keeps the form`() = runTest {
        tracks.correctResponses.fail()
        val vm = vm()
        vm.startEdit()
        vm.onBpmChange("130")
        vm.save()
        assertEquals(t(ApiFailure.Network), vm.uiState.value.error)
        assertEquals("130", vm.uiState.value.bpm)
        assertTrue(changed.isEmpty())
    }

    @Test
    fun `leaving the form sends nothing`() = runTest {
        val vm = vm()
        vm.startEdit()
        vm.onBpmChange("130")
        vm.cancelEdit()
        assertTrue(tracks.correctCalls.isEmpty())
        vm.startEdit()
        assertEquals("120", vm.uiState.value.bpm)
    }

    @Test
    fun `the tempo can be doubled`() = runTest {
        val doubled = track.copy(bpm = 240.0)
        tracks.scaleBpmResponses.succeed(doubled)
        vm().scaleBpm(true)
        assertEquals(listOf("t1" to true), tracks.scaleBpmCalls)
        assertEquals(listOf(doubled), changed)
    }

    @Test
    fun `reset brings the analysis back`() = runTest {
        val analysed = track.copy(bpm = 121.0)
        tracks.clearCorrectionsResponses.succeed(Unit)
        tracks.getResponses.succeed(analysed)
        vm(track.copy(isCorrected = true)).reset()
        assertEquals(listOf("t1"), tracks.clearCorrectionsCalls)
        assertEquals(listOf(analysed), changed)
    }

    @Test
    fun `a style of the owner's own is sent trimmed`() = runTest {
        val vm = vm()
        vm.startEdit()
        vm.onStyleChange("  Deep House ")
        vm.save()
        assertEquals(Corrections(style = Change("Deep House")), tracks.correctCalls.single().second)
    }

    @Test
    fun `only an analysed track can be corrected`() = runTest {
        val states = TrackStatus.entries.filter { vm(track.copy(status = it)).uiState.value.canCorrect }
        assertEquals(listOf(TrackStatus.Ready, TrackStatus.Published, TrackStatus.HeldForReview), states)
    }
}
