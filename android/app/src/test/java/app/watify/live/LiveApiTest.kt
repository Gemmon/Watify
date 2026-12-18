package app.watify.live

import app.watify.ui.testing.testString
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.error.ProblemTranslator
import app.watify.core.session.StoredSession
import app.watify.data.account.SessionState
import app.watify.data.home.HomeRepository
import app.watify.data.home.ShelfKind
import app.watify.data.legal.LegalDoc
import app.watify.data.safety.ReportReason
import app.watify.data.safety.ReportTarget
import app.watify.data.tracks.AnalysisStatus
import app.watify.data.tracks.Change
import app.watify.data.tracks.Corrections
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackFilters
import app.watify.data.tracks.TrackSort
import app.watify.data.tracks.TrackStatus
import app.watify.data.playlists.PlaylistVisibility
import app.watify.data.tracks.Visibility
import app.watify.data.upload.PickedFile
import app.watify.data.upload.UploadContent
import app.watify.data.upload.UploadFiles
import app.watify.data.upload.UploadForm
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadStage
import app.watify.data.upload.Uploader
import app.watify.data.users.FollowList
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The repositories of the app against a running API, worker and storage; skipped without
 * `-Pwatify.live`. They make accounts and close them, so run them on the stack of compose.it.yaml.
 */
class LiveApiTest {
    private val password = "Live-test-1"
    private val run = UUID.randomUUID().toString().take(8)

    /** A track of the backend's own CC0 fixtures. */
    private val audio = File("../../backend/tests/fixtures/cc0/electronic-acid-house-doctor-dreamchip.ogg")
    private val cover = File("src/test/resources/cover.png")
    private val files = UploadFiles { file ->
        val bytes = File(file.uri).readBytes()
        UploadContent(checkNotNull(file.mimeType), bytes.size.toLong()) { ByteArrayInputStream(bytes) }
    }

    private fun live(block: suspend () -> Unit) {
        LiveClient.url()
        runBlocking { withTimeout(5.minutes) { block() } }
    }

    private suspend fun signedUp(name: String): LiveClient {
        val client = LiveClient(files)
        client.account.restore()
        val email = "$name-$run@example.com"
        val terms = client.account.currentTermsVersion().ok()
        client.account.register(email, password, "$name $run", terms).ok()
        assertEquals("registering does not sign in", SessionState.Guest, client.account.session.value)
        val early = client.account.login(email, password) as ApiResult.Failure
        assertEquals(403, (early.failure as ApiFailure.Http).status)
        client.openVerificationLink(email)
        val user = client.account.login(email, password).ok()
        assertEquals("$name $run", user.displayName)
        assertEquals(SessionState.LoggedIn(user), client.account.session.value)
        return client
    }

    private fun picked(file: File, type: String) = PickedFile(file.path, file.name, file.length(), type)

    private suspend fun LiveClient.upload(title: String, visibility: Visibility = Visibility.Public): Track {
        val form = UploadForm(
            title = title,
            audio = picked(audio, "audio/ogg"),
            cover = picked(cover, "image/png"),
            description = "From the live test",
            tags = listOf("live"),
            visibility = visibility,
        )
        jobs.put(UploadJob(title, form, checkNotNull(store.session.value?.user).id))
        assertEquals(Uploader.Outcome.Finished, uploader.run(title))
        val job = checkNotNull(jobs.get(title))
        assertEquals("${job.message}", UploadStage.Ready, job.stage)
        return tracks.get(checkNotNull(job.trackId)).ok()
    }

    @Test
    fun `a track goes from a file to a listener`() = live {
        val creator = signedUp("creator")
        val listener = signedUp("listener")
        val creatorId = checkNotNull(creator.store.session.value?.user).id

        // Upload: private to the creator until it is published (U3, U9).
        val ready = creator.upload("Live $run")
        assertEquals(TrackStatus.Ready, ready.status)
        assertEquals(404, (listener.tracks.get(ready.id) as ApiResult.Failure).status())
        assertEquals(TrackStatus.Published, creator.tracks.publish(ready.id).ok().status)
        // Genre and tempo follow a few seconds later (T6).
        var track = creator.tracks.get(ready.id).ok()
        while (track.isAnalysing) {
            delay(500)
            track = creator.tracks.get(ready.id).ok()
        }
        assertEquals(AnalysisStatus.Done, track.analysisStatus)
        assertNotNull("analysed", track.bpm)
        assertNotNull("has a duration", track.durationSeconds)

        // Reading: the name comes from another call (T1).
        val seen = listener.tracks.list(TrackSort.New).ok().items.first { it.id == track.id }
        assertEquals("creator $run", seen.authorName)
        assertEquals(track.id, listener.tracks.search("Live $run").ok().tracks.items.first().id)
        assertEquals("creator $run", listener.tracks.search("creator $run").ok().users.first().displayName)
        assertTrue(listener.tracks.genres().ok().isNotEmpty())
        assertTrue(listener.tracks.bpmRanges().ok().isNotEmpty())
        val bpm = checkNotNull(track.bpm)
        val near = TrackFilters(bpmMin = bpm - 1, bpmMax = bpm + 1)
        assertTrue(listener.tracks.list(TrackSort.Popular, near).ok().items.any { it.id == track.id })
        listener.tracks.similar(track.id).ok()

        // The presigned links: audio with a range, the waveform and the cover (P1).
        val link = listener.tracks.streamLink(track.id).ok()
        val part = Request.Builder().url(link.url).header("Range", "bytes=100-199").build()
        listener.network.storageClient.newCall(part).execute().use {
            assertEquals(206, it.code)
            assertEquals(100, it.body.bytes().size)
        }
        val peaks = checkNotNull(listener.peaks.peaks(seen)) { "no waveform" }
        assertTrue(peaks.isNotEmpty() && peaks.all { it in 0f..1f })
        listener.network.storageClient.newCall(Request.Builder().url(checkNotNull(seen.coverSmallUrl)).build())
            .execute().use { assertEquals(200, it.code) }

        // Corrections: only what changed is sent, null brings the analysis back (C5).
        val corrected = creator.tracks.correct(track.id, Corrections(bpm = Change(140.0))).ok()
        assertEquals(140.0, corrected.bpm)
        assertEquals(track.genre, corrected.genre)
        assertTrue(corrected.isCorrected)
        assertEquals(track.bpm, creator.tracks.correct(track.id, Corrections(bpm = Change(null))).ok().bpm)
        creator.tracks.scaleBpm(track.id, double = false).ok()
        creator.tracks.clearCorrections(track.id).ok()
        assertFalse(creator.tracks.get(track.id).ok().isCorrected)

        // Likes (T2, T3).
        listener.likes.ensureLoaded().ok()
        listener.likes.setLiked(track.id, true).ok()
        assertEquals(setOf(track.id), listener.likes.likedIds.value)
        assertEquals(listOf(track.id), listener.likes.list().ok().items.map { it.id })
        listener.likes.setLiked(track.id, false).ok()
        assertTrue(listener.likes.list().ok().items.isEmpty())

        // Comments with one level of replies (C1, C2).
        val comment = listener.comments.add(track.id, "Nice").ok()
        val reply = creator.comments.add(track.id, "Thanks", comment.id).ok()
        assertEquals(comment.id, reply.parentId)
        assertTrue(listener.comments.edit(comment.id, "Very nice").ok().isEdited)
        val thread = listener.comments.list(track.id).ok().items.single()
        assertEquals("Very nice", thread.content)
        assertEquals(listOf("Thanks"), thread.replies.map { it.content })
        creator.comments.delete(comment.id).ok()

        // Following and the feed.
        listener.users.setFollowed(creatorId, true).ok()
        val profile = listener.users.profile(creatorId).ok()
        assertTrue(profile.followedByMe)
        assertEquals(1, profile.followers)
        assertEquals("listener $run", creator.users.follows(creatorId, FollowList.Followers).ok().items.single().displayName)
        assertEquals(track.id, listener.home.feed().ok().items.first().id)
        assertEquals(listOf(track.id), listener.users.tracks(creatorId).ok().items.map { it.id })

        // Home.
        val genres = listener.tracks.genres().ok().take(HomeRepository.MIN_GENRES).map { it.name }
        listener.home.setOnboardingGenres(genres).ok()
        assertEquals(genres.toSet(), listener.home.onboardingGenres().ok().toSet())
        ShelfKind.entries.forEach { listener.home.shelf(it).ok() }

        // Reports and blocking (C3, C4).
        listener.safety.report(ReportTarget.Track, track.id, ReportReason.Other, "live test").ok()
        listener.safety.block(creatorId).ok()
        assertEquals(setOf(creatorId), listener.safety.justBlocked.value)
        assertEquals("creator $run", listener.safety.blocked().ok().items.single().displayName)
        assertTrue(listener.tracks.list(TrackSort.New).ok().items.none { it.ownerId == creatorId })
        listener.safety.unblock(creatorId).ok()

        listener.profile.deleteAccount(password).ok()
        assertEquals(SessionState.Guest, listener.account.session.value)
        creator.profile.deleteAccount(password).ok()
    }

    @Test
    fun `playlist positions skip a track the viewer may not see`() = live {
        val owner = signedUp("owner")
        val visible1 = owner.upload("One $run").let { owner.tracks.publish(it.id).ok() }
        val hidden = owner.upload("Hidden $run", Visibility.Private).let { owner.tracks.publish(it.id).ok() }
        val playlist = owner.playlists.create("Live $run", PlaylistVisibility.Public).ok()
        listOf(visible1, hidden, visible1).forEachIndexed { i, t ->
            val added = owner.playlists.addTrack(playlist.id, t.id)
            if (i < 2) added.ok() // the same track twice may be refused
        }
        val mine = owner.playlists.entries(playlist.id).ok()
        assertEquals(visible1.id, mine.first().track.id)

        // Y1 and Y3: addressed by position.
        owner.playlists.move(playlist.id, mine[1].position, mine[0].position).ok()
        val moved = owner.playlists.entries(playlist.id).ok()
        assertEquals(hidden.id, moved.first().track.id)
        val guest = LiveClient()
        val seen = guest.playlists.entries(playlist.id).ok()
        assertTrue(seen.none { it.track.id == hidden.id })
        assertEquals(moved.first { it.track.id == visible1.id }.position, seen.first().position)
        assertNotEquals(0, seen.first().position)

        owner.playlists.removeAt(playlist.id, seen.first().position).ok()
        assertTrue(owner.playlists.entries(playlist.id).ok().none { it.position == 0 && it.track.id == visible1.id })
        assertEquals("Renamed", owner.playlists.update(playlist.id, title = "Renamed").ok().title)
        owner.playlists.delete(playlist.id).ok()
        owner.profile.deleteAccount(password).ok()
    }

    @Test
    fun `a session survives an expired token, a new password and ends with the account`() = live {
        val client = signedUp("session")
        val first = checkNotNull(client.store.session.value)

        // S3: a broken access token answers 401, also on a public read.
        client.store.save(StoredSession(first.tokens.copy(access = "broken"), first.user))
        client.tracks.list(TrackSort.New).ok()
        val second = checkNotNull(client.store.session.value).tokens
        assertNotEquals(first.tokens.refresh, second.refresh)

        // C5 and S13.
        val own = client.profile.get().ok()
        val withBio = client.profile.update(own, "New $run", "About me").ok()
        assertEquals("About me", withBio.bio)
        assertEquals("New $run", withBio.displayName)
        assertNull(client.profile.update(withBio, withBio.displayName, "").ok().bio)
        val image = UploadContent("image/png", cover.length()) { cover.inputStream() }
        assertNotNull(client.profile.setAvatar(image).ok().avatarUrl)
        assertNull(client.profile.clearAvatar().ok().avatarUrl)
        val wrong = client.profile.changePassword("Wrong-pass-1", "Other-pass-1") as ApiResult.Failure
        assertTrue(ProblemTranslator { id, args -> testString(id, *args) }.translate(wrong.failure).isNotBlank())
        client.profile.changePassword(password, "Other-pass-1").ok()
        assertNotEquals(second.refresh, client.store.session.value?.tokens?.refresh)
        client.profile.get().ok()
        val export = ByteArrayOutputStream()
        client.profile.export(export).ok()
        assertTrue("session-$run@example.com" in export.toString())

        client.account.logout()
        assertNull(client.store.session.value)
        client.account.login("session-$run@example.com", "Other-pass-1").ok()
        client.profile.deleteAccount("Other-pass-1").ok()
        assertNull(client.store.session.value)
    }

    @Test
    fun `a guest reads what is public`() = live {
        val guest = LiveClient()
        guest.tracks.list(TrackSort.New).ok()
        guest.tracks.list(TrackSort.Popular).ok()
        guest.tracks.search("a").ok()
        LegalDoc.entries.forEach { assertTrue(guest.legal.text(it).ok().isNotBlank()) }
        guest.account.forgotPassword("nobody-$run@example.com").ok()
    }

    private fun ApiResult.Failure.status() = (failure as? ApiFailure.Http)?.status
}
