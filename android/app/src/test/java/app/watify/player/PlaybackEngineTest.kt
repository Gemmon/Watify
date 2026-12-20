package app.watify.player

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.data.tracks.StreamLink
import app.watify.player.queue.EMPTY_QUEUE
import app.watify.player.queue.Persisted
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.ui.testing.FakeClock
import app.watify.ui.testing.FakeErrorTranslator
import app.watify.ui.testing.FakeLowLevelPlayer
import app.watify.ui.testing.FakePlayerStateStore
import app.watify.ui.testing.FakeTracksRepository
import app.watify.ui.testing.qt
import app.watify.ui.testing.t
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EN1–EN56 w docs/mobile-spec.md — [PlaybackEngine] na fałszywkach. Scope silnika = `backgroundScope`
 * z `runTest` (StandardTestDispatcher, czas wirtualny); po każdej akcji `runCurrent()`.
 * EN14', EN15', EN15a, EN16', EN22', EN28', EN31'–EN33' — „Zmiany po uwagach (29.11)” (etap 7).
 * EN6', EN6a, EN6b — „Play na nagraniu spoza kolejki (29.11, zastępuje EN6)”.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackEngineTest {

    private val low = FakeLowLevelPlayer()
    private val repo = FakeTracksRepository()
    private val store = FakePlayerStateStore()
    private val clock = FakeClock(now = 1_000_000L)

    private val a = qt("a")
    private val b = qt("b")
    private val c = qt("c")
    private val d = qt("d")
    private val x = qt("x")
    private val y = qt("y")

    private val src = QueueSource.Playlist("p1")

    private val skipped = "Skipped a track that is not available"
    private val nothingAvailable = "No track in the queue is available"
    private val playbackFailed = "The track could not be played"

    private fun link(url: String) = ApiResult.Success(StreamLink(url, clock.now + 3_600_000L))
    private fun fail(status: Int) = ApiResult.Failure(ApiFailure.Http(status, null))

    /** Silnik po `restore()` z [persisted] w magazynie. */
    private suspend fun TestScope.engine(persisted: Persisted = Persisted()): PlaybackEngine {
        store.persisted = persisted
        val e = PlaybackEngine(low, repo, store, FakeErrorTranslator(), clock, backgroundScope)
        e.restore()
        runCurrent()
        return e
    }

    /** Gra `tracks[start]` (link [url] wczytany, `low` zgłosił granie). */
    private suspend fun TestScope.playing(
        tracks: List<QueueTrack>,
        start: Int = 0,
        source: QueueSource? = null,
        url: String = "u0",
    ): PlaybackEngine {
        val e = engine()
        repo.streamLinkResponses.enqueue(link(url))
        e.playList(tracks, start, source)
        runCurrent()
        low.emitPlaying()
        runCurrent()
        return e
    }

    /** Jak [playing], potem pauza na pozycji [positionMs]. */
    private suspend fun TestScope.paused(
        tracks: List<QueueTrack>,
        start: Int = 0,
        positionMs: Long = 0,
    ): PlaybackEngine {
        val e = playing(tracks, start)
        low.position = positionMs
        e.pause()
        runCurrent()
        return e
    }

    private fun PlaybackEngine.s() = state.value

    private fun assertNoPlaybackSince(lowMark: Int, linkMark: Int) {
        assertEquals("wywołania low", emptyList<String>(), low.calls.drop(lowMark))
        assertEquals("wywołania streamLink", linkMark, repo.streamLinkCalls.size)
    }

    // --- D-085: prędkość ---

    @Test
    fun `the speed from the settings reaches the player and holds for the next track`() = runTest {
        val e = playing(listOf(a, b))
        e.setSpeed(1.5f)
        val mark = low.calls.size
        repo.streamLinkResponses.enqueue(link("u1"))
        e.next()
        runCurrent()
        assertEquals("speed(1.5)", low.calls[mark - 1])
        assertFalse("a new source does not set it again", low.calls.drop(mark).any { it.startsWith("speed") })
    }

    // --- EN1–EN3: przywracanie ---

    @Test
    fun `EN1 restore przywraca stan wstrzymany bez linku`() = runTest {
        val q = QueueState(listOf(a, b, c), 1)
        val e = engine(Persisted(q, 42_000, 1f, src, listOf(c.uid)))
        val s = e.s()
        assertEquals(q, s.queue)
        assertEquals(setOf(c.uid), s.manual)
        assertEquals(src, s.source)
        assertEquals(42_000L, s.positionMs)
        assertEquals(PlaybackStatus.Paused, s.status)
        assertFalse(s.isPreparing)
        assertTrue(repo.streamLinkCalls.isEmpty())
        assertTrue(low.loads().isEmpty())
    }

    @Test
    fun `EN2 restore przy pustym magazynie daje PlayerUiState()`() = runTest {
        val e = engine()
        assertEquals(PlayerUiState(), e.s())
        assertTrue(repo.streamLinkCalls.isEmpty())
    }

    @Test
    fun `EN3 play po restore wczytuje i gra biezacy od zapamietanej pozycji`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b, c), 1), 42_000, 1f, src, listOf(c.uid)))
        repo.streamLinkResponses.enqueue(link("u1"))
        e.play()
        runCurrent()
        assertEquals(listOf(b.id), repo.streamLinkCalls)
        assertEquals(listOf("load(u1,42000,true)"), low.loads())
    }

    // --- EN4–EN9: zmiany kolejki ---

    @Test
    fun `EN4 playList ustawia kolejke, zeruje manual, zapamietuje zrodlo i gra`() = runTest {
        val e = engine(Persisted(QueueState(listOf(x), 0), manual = listOf(x.uid)))
        val gate = repo.streamLinkResponses.enqueueGate()
        e.playList(listOf(a, b, c), 1, src)
        runCurrent()
        var s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 1), s.queue)
        assertEquals(emptySet<String>(), s.manual)
        assertEquals(src, s.source)
        assertTrue(s.isPreparing)
        assertTrue(s.isActive)
        assertEquals(listOf(b.id), repo.streamLinkCalls)
        assertTrue(low.loads().isEmpty())

        gate.complete(link("u1"))
        runCurrent()
        s = e.s()
        assertFalse(s.isPreparing)
        assertEquals(listOf("load(u1,0,true)"), low.loads())
    }

    @Test
    fun `EN5 playList bez zrodla zeruje wczesniejsze zrodlo`() = runTest {
        val e = playing(listOf(a, b), 0, src)
        assertEquals(src, e.s().source)
        repo.streamLinkResponses.enqueue(link("u2"))
        e.playList(listOf(c, d), 0)
        runCurrent()
        assertNull(e.s().source)
        assertEquals(QueueState(listOf(c, d), 0), e.s().queue)
    }

    // EN6', EN6a, EN6b — „Play na nagraniu spoza kolejki (29.11, zastępuje EN6)”.

    @Test
    fun `EN6' playNow podczas grania - x za biezacym i gra, biezacy w historii`() = runTest {
        val e = playing(listOf(a, b))
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, x, b), 1), s.queue)
        assertEquals(setOf(x.uid), s.manual)
        assertEquals(listOf(a.id, x.id), repo.streamLinkCalls)
        assertEquals("load(ux,0,true)", low.loads().last())
    }

    @Test
    fun `EN6' playNow w srodku kolejki - reczny biezacy zostaje w historii i w manual`() = runTest {
        val e = playingManualB() // [a, b, c], bieżący b (ręczny)
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, x, c), 2), s.queue)
        assertEquals(setOf(b.uid, x.uid), s.manual)
        assertEquals(x.id, repo.streamLinkCalls.last())
        assertEquals("load(ux,0,true)", low.loads().last())
    }

    @Test
    fun `EN6' playNow w pauzie gra x od 0, biezacy w historii`() = runTest {
        val e = paused(listOf(a, b, c), start = 1, positionMs = 20_000)
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, x, c), 2), s.queue)
        assertEquals(setOf(x.uid), s.manual)
        assertEquals(x.id, repo.streamLinkCalls.last())
        assertEquals("load(ux,0,true)", low.loads().last())
        assertTrue(e.s().isActive)
    }

    @Test
    fun `EN6' playNow po restore (biezacy nieskonczony) zostawia biezacy w historii`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), 0), positionMs = 5_000, manual = listOf(a.uid)))
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, x, b), 1), s.queue)
        assertEquals(setOf(a.uid, x.uid), s.manual)
        assertEquals(listOf(x.id), repo.streamLinkCalls)
        assertEquals(listOf("load(ux,0,true)"), low.loads())
    }

    @Test
    fun `EN6a playNow po naturalnym koncu - x za biezacym, biezacy w historii`() = runTest {
        val e = playing(listOf(a, b), start = 1)
        low.emitEnded()
        runCurrent()
        assertEquals(PlaybackStatus.Ended, e.s().status)
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, x), 2), s.queue)
        assertEquals(setOf(x.uid), s.manual)
        assertEquals(x.id, repo.streamLinkCalls.last())
        assertEquals("load(ux,0,true)", low.loads().last())
    }

    @Test
    fun `EN6a playNow po naturalnym koncu recznego - zostaje w historii i w manual`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), 1), manual = listOf(b.uid)))
        repo.streamLinkResponses.enqueue(link("ub"))
        e.play()
        runCurrent()
        low.emitPlaying()
        runCurrent()
        low.emitEnded()
        runCurrent()
        assertEquals(PlaybackStatus.Ended, e.s().status)
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, x), 2), s.queue)
        assertEquals(setOf(b.uid, x.uid), s.manual)
        assertEquals("load(ux,0,true)", low.loads().last())
    }

    @Test
    fun `EN6b playNow bez biezacego wstawia na poczatek bez usuwania`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), -1), manual = listOf(b.uid)))
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(x, a, b), 0), s.queue)
        assertEquals(setOf(b.uid, x.uid), s.manual)
        assertEquals(listOf(x.id), repo.streamLinkCalls)
        assertEquals(listOf("load(ux,0,true)"), low.loads())
    }

    @Test
    fun `EN7 playNow biezacego nagrania podczas grania nic nie robi`() = runTest {
        val e = playing(listOf(a, b))
        val before = e.s()
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        e.playNow(a.copy(uid = "inny-uid"))
        runCurrent()
        assertSame(before.queue, e.s().queue)
        assertEquals(before.manual, e.s().manual)
        assertNoPlaybackSince(lowMark, linkMark)
    }

    @Test
    fun `EN7 playNow biezacego nagrania w pauzie dziala jak play`() = runTest {
        val e = paused(listOf(a, b))
        val before = e.s()
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        e.playNow(a.copy(uid = "inny-uid"))
        runCurrent()
        assertSame(before.queue, e.s().queue)
        assertEquals(before.manual, e.s().manual)
        assertEquals(listOf("play"), low.calls.drop(lowMark))
        assertEquals(linkMark, repo.streamLinkCalls.size)
    }

    @Test
    fun `EN7 playNow biezacego nagrania po restore pobiera link jak play`() = runTest {
        val q = QueueState(listOf(a, b), 0)
        val e = engine(Persisted(q, positionMs = 5_000))
        repo.streamLinkResponses.enqueue(link("u1"))
        e.playNow(a.copy(uid = "inny-uid"))
        runCurrent()
        assertSame(q, e.s().queue)
        assertEquals(emptySet<String>(), e.s().manual)
        assertEquals(listOf(a.id), repo.streamLinkCalls)
        assertEquals(listOf("load(u1,5000,true)"), low.loads())
    }

    @Test
    fun `EN8 playNow na pustej kolejce zeruje zrodlo i gra`() = runTest {
        val e = engine(Persisted(source = src))
        repo.streamLinkResponses.enqueue(link("ux"))
        e.playNow(x)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(x), 0), s.queue)
        assertNull(s.source)
        assertEquals(setOf(x.uid), s.manual)
        assertEquals(listOf(x.id), repo.streamLinkCalls)
        assertEquals(listOf("load(ux,0,true)"), low.loads())
    }

    @Test
    fun `EN9 enqueue wstawia za recznie dodanymi bez zmiany odtwarzania`() = runTest {
        val e = playing(listOf(a, b))
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        e.enqueue(x)
        runCurrent()
        assertEquals(QueueState(listOf(a, x, b), 0), e.s().queue)
        assertEquals(setOf(x.uid), e.s().manual)
        e.enqueue(y)
        runCurrent()
        assertEquals(QueueState(listOf(a, x, y, b), 0), e.s().queue)
        assertEquals(setOf(x.uid, y.uid), e.s().manual)
        assertNoPlaybackSince(lowMark, linkMark)
        assertEquals(PlaybackStatus.Playing, e.s().status)
    }

    // --- EN10–EN13: play / pause ---

    @Test
    fun `EN10 play bez biezacego wybiera pierwszy i gra`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), -1)))
        repo.streamLinkResponses.enqueue(link("u1"))
        e.play()
        runCurrent()
        assertEquals(QueueState(listOf(a, b), 0), e.s().queue)
        assertEquals(listOf(a.id), repo.streamLinkCalls)
        assertEquals(listOf("load(u1,0,true)"), low.loads())
    }

    @Test
    fun `EN11 play po pauzie przy wczytanym linku wola low play bez streamLink`() = runTest {
        val e = paused(listOf(a, b))
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        e.play()
        runCurrent()
        assertEquals(listOf("play"), low.calls.drop(lowMark))
        assertEquals(linkMark, repo.streamLinkCalls.size)
    }

    @Test
    fun `EN12 togglePlayPause przy aktywnym pauzuje, inaczej gra`() = runTest {
        val e = playing(listOf(a, b))
        assertTrue(e.s().isActive)
        var mark = low.calls.size
        e.togglePlayPause()
        runCurrent()
        assertEquals(listOf("pause"), low.calls.drop(mark))
        assertEquals(PlaybackStatus.Paused, e.s().status)

        mark = low.calls.size
        e.togglePlayPause()
        runCurrent()
        assertEquals(listOf("play"), low.calls.drop(mark))
        assertEquals(1, repo.streamLinkCalls.size)
    }

    @Test
    fun `EN12 togglePlayPause po restore pobiera link`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a), 0), positionMs = 1_000))
        repo.streamLinkResponses.enqueue(link("u1"))
        e.togglePlayPause()
        runCurrent()
        assertEquals(listOf(a.id), repo.streamLinkCalls)
        assertEquals(listOf("load(u1,1000,true)"), low.loads())
    }

    @Test
    fun `EN13 pause wola low pause, status Paused i zapisuje stan z pozycja`() = runTest {
        val e = playing(listOf(a, b), 0, src)
        low.position = 7_000
        val saveMark = store.saves.size
        e.pause()
        runCurrent()
        assertEquals("pause", low.calls.last())
        assertEquals(PlaybackStatus.Paused, e.s().status)
        assertFalse(e.s().isActive)
        assertTrue(store.saves.size > saveMark)
        val saved = store.saves.last()
        assertEquals(7_000L, saved.positionMs)
        assertEquals(QueueState(listOf(a, b), 0), saved.queue)
        assertEquals(src, saved.source)
    }

    // --- EN14–EN19: następne / poprzednie ---

    @Test
    fun `EN14' next podczas grania gra nastepny, pominiety zostaje w historii`() = runTest {
        val e = playing(listOf(a, b, c))
        repo.streamLinkResponses.enqueue(link("u2"))
        e.next()
        runCurrent()
        assertEquals(QueueState(listOf(a, b, c), 1), e.s().queue)
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)
        assertEquals("load(u2,0,true)", low.loads().last())
    }

    @Test
    fun `EN14' next w srodku kolejki - historia zostaje`() = runTest {
        val e = playing(listOf(a, b, c, d), start = 1)
        repo.streamLinkResponses.enqueue(link("uc"))
        e.next()
        runCurrent()
        assertEquals(QueueState(listOf(a, b, c, d), 2), e.s().queue)
        assertEquals(c.id, repo.streamLinkCalls.last())
        assertEquals("load(uc,0,true)", low.loads().last())
    }

    @Test
    fun `EN14' next pomijajac reczny zostawia jego uid w manual`() = runTest {
        val e = playingManualB() // [a, b, c], bieżący b (ręczny)
        repo.streamLinkResponses.enqueue(link("uc"))
        e.next()
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 2), s.queue)
        assertTrue(b.uid in s.manual)
        assertEquals(c.id, repo.streamLinkCalls.last())
        assertEquals("load(uc,0,true)", low.loads().last())
    }

    @Test
    fun `EN15a next bez biezacego wybiera pierwszy bez usuwania`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), -1), manual = listOf(a.uid)))
        e.next()
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b), 0), s.queue)
        assertEquals(setOf(a.uid), s.manual)
    }

    @Test
    fun `EN15' next w pauzie przechodzi dalej bez pobierania linku`() = runTest {
        val e = paused(listOf(a, b, c), positionMs = 20_000)
        val lowMark = low.calls.size
        e.next()
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 1), s.queue)
        assertEquals(listOf("unload"), low.calls.drop(lowMark))
        assertEquals(1, repo.streamLinkCalls.size)
        assertEquals(0L, s.positionMs)
        assertEquals(PlaybackStatus.Paused, s.status)
        assertFalse(s.isPreparing)

        // Link pobierany dopiero przy Play.
        repo.streamLinkResponses.enqueue(link("u2"))
        e.play()
        runCurrent()
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)
        assertEquals("load(u2,0,true)", low.loads().last())
    }

    @Test
    fun `EN16' next na ostatnim nic nie robi, bez usuwania`() = runTest {
        val e = playing(listOf(a, b), start = 1)
        val q = e.s().queue
        val lowMark = low.calls.size
        e.next()
        runCurrent()
        assertSame(q, e.s().queue)
        assertEquals(QueueState(listOf(a, b), 1), e.s().queue)
        assertNoPlaybackSince(lowMark, 1)
        assertEquals(PlaybackStatus.Playing, e.s().status)
    }

    @Test
    fun `EN17 previous po ponad 3 s cofa na poczatek biezacego`() = runTest {
        val e = playing(listOf(a, b, c), start = 1)
        low.position = 5_000
        advanceTimeBy(500)
        runCurrent()
        val lowMark = low.calls.size
        e.previous()
        runCurrent()
        assertEquals(listOf("seekTo(0)"), low.calls.drop(lowMark))
        assertEquals(1, e.s().queue.index)
        assertEquals(1, repo.streamLinkCalls.size)
    }

    @Test
    fun `EN17 previous bez wczytanego linku zeruje tylko pozycje`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b, c), 1), positionMs = 42_000))
        e.previous()
        runCurrent()
        assertEquals(0L, e.s().positionMs)
        assertEquals(1, e.s().queue.index)
        assertTrue(low.calls.isEmpty())
        assertTrue(repo.streamLinkCalls.isEmpty())

        repo.streamLinkResponses.enqueue(link("u1"))
        e.play()
        runCurrent()
        assertEquals(listOf("load(u1,0,true)"), low.loads())
    }

    @Test
    fun `EN18 previous do 3 s podczas grania wczytuje i gra poprzedni`() = runTest {
        val e = playing(listOf(a, b, c), start = 1)
        low.position = 3_000
        advanceTimeBy(500)
        runCurrent()
        repo.streamLinkResponses.enqueue(link("u2"))
        e.previous()
        runCurrent()
        assertEquals(0, e.s().queue.index)
        assertEquals(listOf(b.id, a.id), repo.streamLinkCalls)
        assertEquals("load(u2,0,true)", low.loads().last())
    }

    @Test
    fun `EN18 previous do 3 s w pauzie zmienia utwor bez linku`() = runTest {
        val e = paused(listOf(a, b, c), start = 1, positionMs = 2_000)
        val lowMark = low.calls.size
        e.previous()
        runCurrent()
        val s = e.s()
        assertEquals(0, s.queue.index)
        assertEquals(listOf("unload"), low.calls.drop(lowMark))
        assertEquals(1, repo.streamLinkCalls.size)
        assertEquals(0L, s.positionMs)
        assertEquals(PlaybackStatus.Paused, s.status)
    }

    @Test
    fun `EN19 previous na pierwszym cofa na poczatek biezacego`() = runTest {
        val e = playing(listOf(a, b))
        low.position = 1_000
        advanceTimeBy(500)
        runCurrent()
        val lowMark = low.calls.size
        e.previous()
        runCurrent()
        assertEquals(listOf("seekTo(0)"), low.calls.drop(lowMark))
        assertEquals(0, e.s().queue.index)
        assertEquals(1, repo.streamLinkCalls.size)
    }

    /** The bug of #182: skipping used to remove the tracks, so there was nothing to go back to. */
    @Test
    fun `from the first track to the fifth with next, and back with previous`() = runTest {
        val tracks = listOf(a, b, c, d, x, y)
        val e = playing(tracks)
        fun step(expected: Int, move: () -> Unit) {
            repo.streamLinkResponses.enqueue(link("u$expected"))
            move()
            runCurrent()
            low.emitPlaying()
            runCurrent()
            assertEquals(QueueState(tracks, expected), e.s().queue)
            assertEquals("load(u$expected,0,true)", low.loads().last())
        }
        for (i in 1..4) step(i) { e.next() }
        for (i in 3 downTo 0) step(i) { e.previous() }
    }

    @Test
    fun `previous goes back after a jump ahead and after a track from outside the queue`() = runTest {
        val e = paused(listOf(a, b, c))
        repeat(2) { repo.streamLinkResponses.enqueue(link("u")) }
        e.jumpTo(2)
        runCurrent()
        e.previous()
        assertEquals(a, e.s().current)
        e.playNow(x)
        runCurrent()
        e.previous()
        assertEquals(a, e.s().current)
    }

    // --- EN20–EN21: koniec utworu ---

    @Test
    fun `EN20 koniec utworu przy nastepnym wczytuje i gra nastepny`() = runTest {
        val e = playing(listOf(a, b))
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitEnded()
        runCurrent()
        assertEquals(1, e.s().queue.index)
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)
        assertEquals("load(u2,0,true)", low.loads().last())
    }

    @Test
    fun `EN21 koniec ostatniego - Ended, pozycja na koncu, play od poczatku`() = runTest {
        val e = playing(listOf(a, b), start = 1)
        low.duration = 90_000
        low.emitStateChanged()
        runCurrent()
        low.position = 90_000
        low.emitEnded()
        runCurrent()
        val s = e.s()
        assertEquals(1, s.queue.index)
        assertEquals(PlaybackStatus.Ended, s.status)
        assertEquals(90_000L, s.durationMs)
        assertEquals(s.durationMs, s.positionMs)
        assertEquals(1, repo.streamLinkCalls.size)

        val lowMark = low.calls.size
        e.play()
        runCurrent()
        assertEquals(listOf("seekTo(0)", "play"), low.calls.drop(lowMark))
        assertEquals(1, repo.streamLinkCalls.size)
    }

    // --- EN22–EN30: skok, usuwanie, przesuwanie, źródło ---

    @Test
    fun `EN22' jumpTo w przod - wskazany za biezacym, przeskoczone zostaja w nadchodzacych`() = runTest {
        val e = playing(listOf(a, b, c, d), start = 1)
        repo.streamLinkResponses.enqueue(link("ud"))
        e.jumpTo(3)
        runCurrent()
        assertEquals(QueueState(listOf(a, b, d, c), 2), e.s().queue)
        assertEquals(d.id, repo.streamLinkCalls.last())
        assertEquals("load(ud,0,true)", low.loads().last())
    }

    @Test
    fun `EN22' jumpTo w pauzie tez startuje`() = runTest {
        val e = paused(listOf(a, b, c), positionMs = 10_000)
        repo.streamLinkResponses.enqueue(link("u2"))
        e.jumpTo(1)
        runCurrent()
        assertEquals(QueueState(listOf(a, b, c), 1), e.s().queue)
        assertEquals(b.id, repo.streamLinkCalls.last())
        assertEquals("load(u2,0,true)", low.loads().last())
        assertTrue(e.s().isActive)
    }

    @Test
    fun `EN22' jumpTo w przod pomijajac reczny zostawia jego uid w manual`() = runTest {
        val e = playingManualB() // [a, b, c], bieżący b (ręczny)
        repo.streamLinkResponses.enqueue(link("uc"))
        e.jumpTo(2)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 2), s.queue)
        assertTrue(b.uid in s.manual)
        assertEquals("load(uc,0,true)", low.loads().last())
    }

    @Test
    fun `EN22' jumpTo wstecz - biezacy przechodzi do historii, gra od 0`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b, c), 2), manual = listOf(c.uid)))
        repo.streamLinkResponses.enqueue(link("ua"))
        e.jumpTo(0)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 0), s.queue)
        assertEquals(setOf(c.uid), s.manual)
        assertEquals(listOf(a.id), repo.streamLinkCalls)
        assertEquals(listOf("load(ua,0,true)"), low.loads())
    }

    @Test
    fun `EN22' jumpTo bez biezacego nic nie usuwa`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b, c), -1)))
        repo.streamLinkResponses.enqueue(link("ub"))
        e.jumpTo(1)
        runCurrent()
        assertEquals(QueueState(listOf(a, b, c), 1), e.s().queue)
        assertEquals(listOf("load(ub,0,true)"), low.loads())
    }

    @Test
    fun `EN23 jumpTo poza zakresem nic nie robi`() = runTest {
        val e = playing(listOf(a, b))
        val q = e.s().queue
        val lowMark = low.calls.size
        e.jumpTo(2)
        e.jumpTo(-1)
        runCurrent()
        assertSame(q, e.s().queue)
        assertNoPlaybackSince(lowMark, 1)
    }

    /** Gra `b` w kolejce [a, b, c]; b dodane ręcznie (stan z `restore()` z `manual = [b]`, potem `play()`). */
    private suspend fun TestScope.playingManualB(): PlaybackEngine {
        val e = engine(Persisted(QueueState(listOf(a, b, c), 1), manual = listOf(b.uid)))
        repo.streamLinkResponses.enqueue(link("ub"))
        e.play()
        runCurrent()
        low.emitPlaying()
        runCurrent()
        assertEquals(QueueState(listOf(a, b, c), 1), e.s().queue)
        assertEquals(setOf(b.uid), e.s().manual)
        return e
    }

    @Test
    fun `EN24 removeAt biezacego podczas grania gra nowy biezacy i czysci manual`() = runTest {
        val e = playingManualB()
        repo.streamLinkResponses.enqueue(link("uc"))
        e.removeAt(1)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, c), 1), s.queue)
        assertFalse(b.uid in s.manual)
        assertEquals(c.id, repo.streamLinkCalls.last())
        assertEquals("load(uc,0,true)", low.loads().last())
    }

    @Test
    fun `EN24 removeAt biezacego w pauzie jak EN15`() = runTest {
        val e = playingManualB()
        low.position = 9_000
        e.pause()
        runCurrent()
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        e.removeAt(1)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, c), 1), s.queue)
        assertFalse(b.uid in s.manual)
        assertEquals(listOf("unload"), low.calls.drop(lowMark))
        assertEquals(linkMark, repo.streamLinkCalls.size)
        assertEquals(0L, s.positionMs)
        assertEquals(PlaybackStatus.Paused, s.status)
    }

    @Test
    fun `EN25 removeAt ostatniego elementu - pusta kolejka, Idle, zrodlo zostaje`() = runTest {
        val e = playing(listOf(a), 0, src)
        val lowMark = low.calls.size
        e.removeAt(0)
        runCurrent()
        val s = e.s()
        assertEquals(EMPTY_QUEUE, s.queue)
        assertTrue("unload" in low.calls.drop(lowMark))
        assertEquals(PlaybackStatus.Idle, s.status)
        assertEquals(src, s.source)
        assertNull(s.current)
    }

    @Test
    fun `EN26 removeAt innego niz biezacy nie zmienia odtwarzania`() = runTest {
        val e = playing(listOf(a, b, c), start = 1)
        val lowMark = low.calls.size
        e.removeAt(2)
        runCurrent()
        assertEquals(QueueState(listOf(a, b), 1), e.s().queue)
        e.removeAt(0)
        runCurrent()
        assertEquals(QueueState(listOf(b), 0), e.s().queue)
        assertNoPlaybackSince(lowMark, 1)
        assertEquals(PlaybackStatus.Playing, e.s().status)
    }

    @Test
    fun `EN27 move przesuwa bez zmiany odtwarzania, manual i zrodla`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b, c), 0), source = src, manual = listOf(b.uid)))
        e.move(0, 2)
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(b, c, a), 2), s.queue)
        assertEquals(setOf(b.uid), s.manual)
        assertEquals(src, s.source)
        assertTrue(low.calls.isEmpty())
        assertTrue(repo.streamLinkCalls.isEmpty())
    }

    @Test
    fun `EN27 move podczas grania nie zmienia odtwarzania`() = runTest {
        val e = playing(listOf(a, b, c))
        val lowMark = low.calls.size
        e.move(2, 0)
        runCurrent()
        assertEquals(QueueState(listOf(c, a, b), 1), e.s().queue)
        assertNoPlaybackSince(lowMark, 1)
    }

    @Test
    fun `EN28' clearManual usuwa reczne z nadchodzacych, historia zachowuje znaczek`() = runTest {
        // Bieżący c; a (historia) i c (bieżący) ręczne zostają, d i x (nadchodzące) znikają.
        val e = engine(
            Persisted(
                QueueState(listOf(a, b, c, d, x), 2),
                source = src,
                manual = listOf(a.uid, c.uid, d.uid, x.uid),
            ),
        )
        e.clearManual()
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 2), s.queue)
        assertEquals(setOf(a.uid, c.uid), s.manual)
        assertEquals(src, s.source)
        assertTrue(low.calls.isEmpty())
        assertTrue(repo.streamLinkCalls.isEmpty())
    }

    @Test
    fun `EN28' clearManual podczas grania nie zmienia odtwarzania`() = runTest {
        val e = playing(listOf(a, b, c), source = src)
        e.enqueue(x)
        runCurrent()
        assertEquals(QueueState(listOf(a, x, b, c), 0), e.s().queue)
        val lowMark = low.calls.size
        e.clearManual()
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 0), s.queue)
        assertEquals(emptySet<String>(), s.manual)
        assertEquals(src, s.source)
        assertNoPlaybackSince(lowMark, 1)
        assertEquals(PlaybackStatus.Playing, s.status)
    }

    @Test
    fun `EN29 playlistItemsAdded przy tym zrodle dopisuje na koniec`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), 0), source = src, manual = listOf(b.uid)))
        e.playlistItemsAdded(src.id, listOf(x, c))
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, x, c), 0), s.queue)
        assertEquals(setOf(b.uid), s.manual)
        assertEquals(src, s.source)
        assertTrue(low.calls.isEmpty())
    }

    @Test
    fun `EN30 playlistItemsAdded przy innym zrodle nic nie robi`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), 0), source = src))
        val q = e.s().queue
        e.playlistItemsAdded("inna", listOf(x))
        runCurrent()
        assertSame(q, e.s().queue)
    }

    @Test
    fun `EN30 playlistItemsAdded bez zrodla nic nie robi`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), 0)))
        val q = e.s().queue
        e.playlistItemsAdded(src.id, listOf(x))
        runCurrent()
        assertSame(q, e.s().queue)
    }

    // --- EN31–EN35: niedostępne nagrania ---

    @Test
    fun `EN31' 404 usuwa nagranie z kolejki i gra nastepne`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(404))
        repo.streamLinkResponses.enqueue(link("u2"))
        e.playList(listOf(a, b, c), 0)
        runCurrent()
        val s = e.s()
        assertEquals(skipped, s.notice)
        assertEquals(QueueState(listOf(b, c), 0), s.queue)
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)
        assertEquals(listOf("load(u2,0,true)"), low.loads())
    }

    @Test
    fun `EN31' 403 usuwa nagranie z kolejki i gra nastepne`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(403))
        repo.streamLinkResponses.enqueue(link("u2"))
        e.playList(listOf(a, b, c), 0)
        runCurrent()
        assertEquals(skipped, e.s().notice)
        assertEquals(QueueState(listOf(b, c), 0), e.s().queue)
        assertEquals(listOf("load(u2,0,true)"), low.loads())
    }

    @Test
    fun `EN31' 422 usuwa nagranie z kolejki i gra nastepne`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(422))
        repo.streamLinkResponses.enqueue(link("u2"))
        e.playList(listOf(a, b, c), 0)
        runCurrent()
        assertEquals(skipped, e.s().notice)
        assertEquals(QueueState(listOf(b, c), 0), e.s().queue)
        assertEquals(listOf("load(u2,0,true)"), low.loads())
    }

    @Test
    fun `EN31' niedostepne w srodku - historia zostaje, gra nastepne`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(404))
        repo.streamLinkResponses.enqueue(link("uc"))
        e.playList(listOf(a, b, c), 1)
        runCurrent()
        val s = e.s()
        assertEquals(skipped, s.notice)
        assertEquals(QueueState(listOf(a, c), 1), s.queue)
        assertEquals(listOf(b.id, c.id), repo.streamLinkCalls)
        assertEquals(listOf("load(uc,0,true)"), low.loads())
    }

    @Test
    fun `EN31' niedostepne reczne usuwa uid z manual`() = runTest {
        // [a, b, c], bieżący b (ręczny) — stan z restore(), play() pobiera link b.
        val e = engine(Persisted(QueueState(listOf(a, b, c), 1), manual = listOf(b.uid)))
        repo.streamLinkResponses.enqueue(fail(404)) // b
        repo.streamLinkResponses.enqueue(link("uc"))
        e.play()
        runCurrent()
        val s = e.s()
        assertEquals(skipped, s.notice)
        assertEquals(QueueState(listOf(a, c), 1), s.queue)
        assertFalse(b.uid in s.manual)
        assertEquals(listOf(b.id, c.id), repo.streamLinkCalls)
        assertEquals("load(uc,0,true)", low.loads().last())
    }

    @Test
    fun `EN31' kolejne niedostepne usuwane po kolei`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(404)) // a
        repo.streamLinkResponses.enqueue(fail(403)) // b
        repo.streamLinkResponses.enqueue(link("uc"))
        e.playList(listOf(a, b, c), 0)
        runCurrent()
        val s = e.s()
        assertEquals(skipped, s.notice)
        assertEquals(QueueState(listOf(c), 0), s.queue)
        assertEquals(listOf(a.id, b.id, c.id), repo.streamLinkCalls)
        assertEquals(listOf("load(uc,0,true)"), low.loads())
    }

    @Test
    fun `EN32' wszystkie pozycje niedostepne - pusta kolejka, Idle, komunikat`() = runTest {
        val e = engine()
        repeat(3) { repo.streamLinkResponses.enqueue(fail(404)) }
        repo.streamLinkResponses.enqueue(link("nie-powinno-byc-uzyte"))
        e.playList(listOf(a, b, c), 0)
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()
        val s = e.s()
        assertEquals(nothingAvailable, s.notice)
        assertEquals(EMPTY_QUEUE, s.queue)
        assertEquals(PlaybackStatus.Idle, s.status)
        assertFalse(s.isPreparing)
        assertFalse(s.isActive)
        assertNull(s.current)
        assertEquals(listOf(a.id, b.id, c.id), repo.streamLinkCalls)
        assertTrue(low.loads().isEmpty())
    }

    @Test
    fun `EN32' jedyne nagranie niedostepne - pusta kolejka, Idle, komunikat`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(422))
        repo.streamLinkResponses.enqueue(link("nie-powinno-byc-uzyte"))
        e.playList(listOf(a), 0)
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()
        val s = e.s()
        assertEquals(nothingAvailable, s.notice)
        assertEquals(EMPTY_QUEUE, s.queue)
        assertEquals(PlaybackStatus.Idle, s.status)
        assertEquals(listOf(a.id), repo.streamLinkCalls)
        assertTrue(low.loads().isEmpty())
    }

    @Test
    fun `EN33' niedostepne ostatnie nagranie - usuniete, pauza na poprzednim z SKIPPED`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(404))
        repo.streamLinkResponses.enqueue(link("nie-powinno-byc-uzyte"))
        e.playList(listOf(a, b), 1)
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()
        val s = e.s()
        assertEquals(skipped, s.notice)
        assertEquals(QueueState(listOf(a), 0), s.queue)
        assertEquals(a, s.current)
        assertEquals(PlaybackStatus.Paused, s.status)
        assertFalse(s.isPreparing)
        assertFalse(s.isActive)
        assertEquals(listOf(b.id), repo.streamLinkCalls)
        assertTrue(low.loads().isEmpty())
    }

    @Test
    fun `EN34 inna porazka streamLink zatrzymuje z przetlumaczonym komunikatem`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        e.playList(listOf(a, b), 0)
        runCurrent()
        val s = e.s()
        assertEquals(t(ApiFailure.Network), s.notice)
        assertEquals(PlaybackStatus.Paused, s.status)
        assertFalse(s.isPreparing)
        assertEquals(0, s.queue.index)
        assertEquals(listOf(a.id), repo.streamLinkCalls)
        assertTrue(low.loads().isEmpty())
    }

    @Test
    fun `EN34 Http 500 to inna porazka - bez pomijania`() = runTest {
        val e = engine()
        val f = ApiFailure.Http(500, null)
        repo.streamLinkResponses.enqueue(ApiResult.Failure(f))
        e.playList(listOf(a, b), 0)
        runCurrent()
        assertEquals(t(f), e.s().notice)
        assertEquals(PlaybackStatus.Paused, e.s().status)
        assertEquals(listOf(a.id), repo.streamLinkCalls)
    }

    @Test
    fun `EN35 start grania ustawia Playing`() = runTest {
        // Licznik porażek z EN32 (etap 6) znika (zmiany 29.11) — sprawdzany tylko status.
        val e = engine()
        repo.streamLinkResponses.enqueue(fail(404)) // a
        repo.streamLinkResponses.enqueue(link("u2")) // b
        e.playList(listOf(a, b), 0)
        runCurrent()
        low.emitPlaying()
        runCurrent()
        assertEquals(PlaybackStatus.Playing, e.s().status)
        assertEquals(QueueState(listOf(b), 0), e.s().queue)
    }

    // --- EN36–EN38: błąd odtwarzania, wyścigi ---

    @Test
    fun `EN36 blad odtwarzania odswieza link i wznawia od pozycji bledu`() = runTest {
        val e = playing(listOf(a, b))
        clock.now += 10_001
        low.position = 20_000
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitError()
        runCurrent()
        assertEquals(listOf(a.id, a.id), repo.streamLinkCalls)
        assertEquals("load(u2,20000,true)", low.loads().last())
        assertNull(e.s().notice)
        assertEquals(0, e.s().queue.index)
    }

    @Test
    fun `EN36 pierwszy blad zaraz po starcie - nigdy nie odswiezano`() = runTest {
        // EN48: pierwsze pobranie linku przy starcie utworu nie jest „odświeżeniem” z EN36.
        val e = playing(listOf(a, b))
        low.position = 1_000
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitError()
        runCurrent()
        assertEquals(listOf(a.id, a.id), repo.streamLinkCalls)
        assertEquals("load(u2,1000,true)", low.loads().last())
        assertNull(e.s().notice)
    }

    @Test
    fun `EN37 drugi blad w ciagu 10 s od odswiezenia zatrzymuje`() = runTest {
        val e = playing(listOf(a, b))
        clock.now += 60_000
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitError()
        runCurrent()
        assertEquals(2, repo.streamLinkCalls.size)
        low.emitPlaying()
        runCurrent()

        clock.now += 5_000
        val loadsBefore = low.loads().size
        low.emitError()
        runCurrent()
        val s = e.s()
        assertEquals(2, repo.streamLinkCalls.size)
        assertEquals(loadsBefore, low.loads().size)
        assertEquals(PlaybackStatus.Paused, s.status)
        assertEquals(playbackFailed, s.notice)
        assertFalse(s.isActive)
    }

    @Test
    fun `EN37 limit 10 s liczony dla uid - inny utwor odswieza`() = runTest {
        val e = playing(listOf(a, b))
        clock.now += 60_000
        repo.streamLinkResponses.enqueue(link("ua2"))
        low.emitError()
        runCurrent()
        low.emitPlaying()
        runCurrent()

        repo.streamLinkResponses.enqueue(link("ub1"))
        e.next()
        runCurrent()
        low.emitPlaying()
        runCurrent()
        clock.now += 2_000
        low.position = 4_000
        repo.streamLinkResponses.enqueue(link("ub2"))
        low.emitError()
        runCurrent()
        assertEquals(listOf(a.id, a.id, b.id, b.id), repo.streamLinkCalls)
        assertEquals("load(ub2,4000,true)", low.loads().last())
        assertNull(e.s().notice)
    }

    @Test
    fun `EN38 odpowiedz dla starego utworu po zmianie biezacego ignorowana`() = runTest {
        val e = engine()
        val gateA = repo.streamLinkResponses.enqueueGate()
        repo.streamLinkResponses.enqueue(link("ub"))
        e.playList(listOf(a, b), 0)
        runCurrent()
        e.next()
        runCurrent()
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)
        assertEquals(listOf("load(ub,0,true)"), low.loads())

        gateA.complete(link("ua-stary"))
        runCurrent()
        assertEquals(listOf("load(ub,0,true)"), low.loads())
        assertEquals(QueueState(listOf(a, b), 1), e.s().queue)
        assertFalse(e.s().isPreparing)
    }

    // --- EN39–EN42: pozycja ---

    @Test
    fun `EN39 seekTo przy wczytanym linku`() = runTest {
        val e = playing(listOf(a, b))
        e.seekTo(15_000)
        assertEquals(15_000L, e.s().positionMs)
        assertEquals("seekTo(15000)", low.calls.last())
    }

    @Test
    fun `EN40 seekTo bez wczytanego linku zapamietuje pozycje dla play`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), 0), positionMs = 42_000))
        e.seekTo(10_000)
        assertEquals(10_000L, e.s().positionMs)
        runCurrent()
        assertTrue(low.calls.isEmpty())

        repo.streamLinkResponses.enqueue(link("u1"))
        e.play()
        runCurrent()
        assertEquals(listOf("load(u1,10000,true)"), low.loads())
    }

    @Test
    fun `EN40 seekTo po next w pauzie zapamietuje pozycje dla play`() = runTest {
        val e = paused(listOf(a, b))
        e.next()
        runCurrent()
        e.seekTo(7_000)
        assertEquals(7_000L, e.s().positionMs)
        assertFalse(low.calls.last().startsWith("seekTo"))

        repo.streamLinkResponses.enqueue(link("u2"))
        e.play()
        runCurrent()
        assertEquals("load(u2,7000,true)", low.loads().last())
    }

    @Test
    fun `EN41 w trakcie grania pozycja co 500 ms`() = runTest {
        val e = playing(listOf(a, b))
        low.position = 1_234
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1_234L, e.s().positionMs)
        low.position = 1_734
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1_734L, e.s().positionMs)
    }

    @Test
    fun `EN42 w trakcie grania zapis pozycji co okolo 5 s`() = runTest {
        playing(listOf(a, b))
        low.position = 33_000
        val mark = store.saves.size
        advanceTimeBy(5_500)
        runCurrent()
        assertTrue(
            "oczekiwano zapisu z pozycją 33000: ${store.saves.drop(mark)}",
            store.saves.drop(mark).any { it.positionMs == 33_000L },
        )
    }

    // --- EN43–EN47 ---

    private fun assertLastSaveMatches(e: PlaybackEngine) {
        val s = e.s()
        val saved = store.saves.last()
        assertEquals(s.queue, saved.queue)
        assertEquals(s.source, saved.source)
        assertEquals(s.manual, saved.manual.toSet())
        assertEquals(1f, saved.volume)
        assertEquals(s.positionMs, saved.positionMs)
    }

    @Test
    fun `EN43 kazda zmiana kolejki, manual lub zrodla zapisuje stan`() = runTest {
        // Przyjęto: zapis startuje od razu (bez debounce) — wystarczy runCurrent().
        val e = engine()
        repo.streamLinkResponses.enqueue(link("u1"))
        e.playList(listOf(a, b, c), 0, src)
        runCurrent()
        assertLastSaveMatches(e)
        assertEquals(QueueState(listOf(a, b, c), 0), store.saves.last().queue)
        assertEquals(src, store.saves.last().source)

        var mark = store.saves.size
        e.enqueue(x)
        runCurrent()
        assertTrue(store.saves.size > mark)
        assertLastSaveMatches(e)
        assertEquals(listOf(x.uid), store.saves.last().manual)

        mark = store.saves.size
        e.move(3, 2)
        runCurrent()
        assertTrue(store.saves.size > mark)
        assertLastSaveMatches(e)

        mark = store.saves.size
        e.removeAt(3)
        runCurrent()
        assertTrue(store.saves.size > mark)
        assertLastSaveMatches(e)

        mark = store.saves.size
        e.playlistItemsAdded(src.id, listOf(d))
        runCurrent()
        assertTrue(store.saves.size > mark)
        assertLastSaveMatches(e)

        mark = store.saves.size
        e.clearManual()
        runCurrent()
        assertTrue(store.saves.size > mark)
        assertLastSaveMatches(e)
        assertEquals(emptyList<String>(), store.saves.last().manual)
    }

    @Test
    fun `EN44 dismissNotice czysci komunikat`() = runTest {
        val e = engine()
        repo.streamLinkResponses.enqueue(ApiResult.Failure(ApiFailure.Network))
        e.playList(listOf(a), 0)
        runCurrent()
        assertEquals(t(ApiFailure.Network), e.s().notice)
        e.dismissNotice()
        runCurrent()
        assertNull(e.s().notice)
    }

    @Test
    fun `EN45 durationMs z utworu, potem z odtwarzacza`() = runTest {
        val e = engine(Persisted(QueueState(listOf(qt("a", 100.0), qt("b", null)), 0)))
        assertEquals(100_000L, e.s().durationMs)

        repo.streamLinkResponses.enqueue(link("u1"))
        e.play()
        runCurrent()
        low.duration = 90_000
        low.emitPlaying()
        runCurrent()
        assertEquals(90_000L, e.s().durationMs)
    }

    @Test
    fun `EN45 durationMs null bez biezacego i bez dlugosci`() = runTest {
        assertNull(engine().s().durationMs)
        val e = engine(Persisted(QueueState(listOf(qt("b", null)), 0)))
        assertNull(e.s().durationMs)
        val e2 = engine(Persisted(QueueState(listOf(qt("a", 61.5)), -1)))
        assertNull(e2.s().durationMs)
    }

    @Test
    fun `EN46 buforowanie przy checi grania daje Buffering`() = runTest {
        val e = playing(listOf(a, b))
        low.emitBuffering()
        runCurrent()
        assertEquals(PlaybackStatus.Buffering, e.s().status)
        assertTrue(e.s().isActive)
        low.emitPlaying()
        runCurrent()
        assertEquals(PlaybackStatus.Playing, e.s().status)
    }

    @Test
    fun `EN47 po release wywolania nic nie robia, petle zatrzymane`() = runTest {
        val e = playing(listOf(a, b))
        e.release()
        runCurrent()
        assertNull("release odłącza słuchacza od low", low.listener)
        val before = e.s()
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        val saveMark = store.saves.size

        repo.streamLinkResponses.enqueue(link("u9"))
        e.playList(listOf(c, d), 0)
        e.playNow(x)
        e.enqueue(y)
        e.next()
        e.previous()
        e.jumpTo(1)
        e.removeAt(0)
        e.move(0, 1)
        e.clearManual()
        e.playlistItemsAdded("p1", listOf(x))
        e.play()
        e.pause()
        e.togglePlayPause()
        e.seekTo(5_000)
        e.dismissNotice()
        low.position = 50_000
        runCurrent()
        advanceTimeBy(20_000)
        runCurrent()

        assertEquals(before, e.s())
        assertNoPlaybackSince(lowMark, linkMark)
        assertEquals(saveMark, store.saves.size)
    }

    // --- EN48–EN56: rozstrzygnięcia po rundzie 1 ---

    @Test
    fun `EN48 pierwsze pobranie linku nie jest odswiezeniem - blad zaraz po starcie odswieza`() = runTest {
        val e = playing(listOf(a, b))
        // Zegar bez zmian: start utworu i błąd w tej samej chwili.
        low.position = 500
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitError()
        runCurrent()
        assertEquals(listOf(a.id, a.id), repo.streamLinkCalls)
        assertEquals("load(u2,500,true)", low.loads().last())
        assertNull(e.s().notice)
        assertTrue(e.s().isActive)
    }

    @Test
    fun `EN48 odswiezenie gdy od ostatniego minelo dokladnie 10000 ms`() = runTest {
        val e = playing(listOf(a, b))
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitError() // pierwsze odświeżenie (czas T)
        runCurrent()
        low.emitPlaying()
        runCurrent()

        clock.now += 10_000
        low.position = 3_000
        repo.streamLinkResponses.enqueue(link("u3"))
        low.emitError()
        runCurrent()
        assertEquals(listOf(a.id, a.id, a.id), repo.streamLinkCalls)
        assertEquals("load(u3,3000,true)", low.loads().last())
        assertNull(e.s().notice)
    }

    @Test
    fun `EN48 blad po 9999 ms od odswiezenia zatrzymuje`() = runTest {
        val e = playing(listOf(a, b))
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitError()
        runCurrent()
        low.emitPlaying()
        runCurrent()

        clock.now += 9_999
        low.emitError()
        runCurrent()
        assertEquals(2, repo.streamLinkCalls.size)
        assertEquals(PlaybackStatus.Paused, e.s().status)
        assertEquals(playbackFailed, e.s().notice)
    }

    @Test
    fun `EN48 odswiezenie innego uid nie blokuje odswiezenia biezacego`() = runTest {
        val e = playing(listOf(a, b))
        repo.streamLinkResponses.enqueue(link("ua2"))
        low.emitError() // odświeżenie a
        runCurrent()
        low.emitPlaying()
        runCurrent()

        repo.streamLinkResponses.enqueue(link("ub1"))
        e.next()
        runCurrent()
        low.emitPlaying()
        runCurrent()
        // Zegar bez zmian: b nigdy nie był odświeżany (start b się nie liczy).
        low.position = 2_000
        repo.streamLinkResponses.enqueue(link("ub2"))
        low.emitError()
        runCurrent()
        assertEquals(listOf(a.id, a.id, b.id, b.id), repo.streamLinkCalls)
        assertEquals("load(ub2,2000,true)", low.loads().last())
        assertNull(e.s().notice)
    }

    @Test
    fun `EN49 po EN37 play pobiera nowy link od pozycji bledu`() = runTest {
        val e = playing(listOf(a, b))
        clock.now += 60_000
        low.position = 20_000
        repo.streamLinkResponses.enqueue(link("u2"))
        low.emitError()
        runCurrent()
        low.emitPlaying()
        runCurrent()

        clock.now += 5_000
        low.position = 25_000
        low.emitError()
        runCurrent()
        assertEquals(playbackFailed, e.s().notice)
        assertEquals(PlaybackStatus.Paused, e.s().status)
        assertEquals(2, repo.streamLinkCalls.size)

        val lowMark = low.calls.size
        repo.streamLinkResponses.enqueue(link("u3"))
        e.play()
        runCurrent()
        assertEquals(listOf(a.id, a.id, a.id), repo.streamLinkCalls)
        assertEquals(listOf("load(u3,25000,true)"), low.calls.drop(lowMark).filter { it.startsWith("load(") })
        assertFalse("bez low.play() na zapomnianym linku", "play" in low.calls.drop(lowMark))
        assertEquals(0, e.s().queue.index)
    }

    @Test
    fun `EN50 previous porownuje state positionMs, nie low positionMs`() = runTest {
        val e = playing(listOf(a, b), start = 1)
        // low jest już daleko, ale stan jeszcze nie odświeżony (brak taktu 500 ms).
        low.position = 10_000
        repo.streamLinkResponses.enqueue(link("ua"))
        e.previous()
        runCurrent()
        assertEquals(0, e.s().queue.index)
        assertEquals(listOf(b.id, a.id), repo.streamLinkCalls)
    }

    @Test
    fun `EN50 previous po takcie 500 ms widzi pozycje ze stanu`() = runTest {
        val e = playing(listOf(a, b), start = 1)
        low.position = 10_000
        advanceTimeBy(500)
        runCurrent()
        assertEquals(10_000L, e.s().positionMs)
        // low cofnął się, stan jeszcze nie — decyduje stan (> 3000 → początek bieżącego).
        low.position = 1_000
        val linkMark = repo.streamLinkCalls.size
        e.previous()
        runCurrent()
        assertEquals(1, e.s().queue.index)
        assertEquals("seekTo(0)", low.calls.last())
        assertEquals(linkMark, repo.streamLinkCalls.size)
    }

    @Test
    fun `EN50 previous po seekTo widzi nowa pozycje od razu`() = runTest {
        val e = playing(listOf(a, b), start = 1)
        e.seekTo(8_000)
        val linkMark = repo.streamLinkCalls.size
        e.previous()
        runCurrent()
        assertEquals(1, e.s().queue.index)
        assertEquals("seekTo(0)", low.calls.last())
        assertEquals(linkMark, repo.streamLinkCalls.size)
    }

    @Test
    fun `EN51 pauza z zewnatrz zeruje chec grania i zapisuje stan`() = runTest {
        val e = playing(listOf(a, b, c), 0, src)
        low.position = 12_000
        val saveMark = store.saves.size
        low.emitPlaying(false) // np. odłączone słuchawki
        runCurrent()
        val s = e.s()
        assertEquals(PlaybackStatus.Paused, s.status)
        assertFalse(s.isActive)
        assertTrue("oczekiwano zapisu po pauzie z zewnątrz", store.saves.size > saveMark)
        val saved = store.saves.last()
        assertEquals(QueueState(listOf(a, b, c), 0), saved.queue)
        assertEquals(src, saved.source)
        assertEquals(12_000L, saved.positionMs)
    }

    @Test
    fun `EN51 po pauzie z zewnatrz next nie wznawia`() = runTest {
        val e = playing(listOf(a, b, c))
        low.emitPlaying(false)
        runCurrent()
        val linkMark = repo.streamLinkCalls.size
        e.next()
        runCurrent()
        val s = e.s()
        assertEquals(QueueState(listOf(a, b, c), 1), s.queue) // EN15'
        assertEquals(PlaybackStatus.Paused, s.status)
        assertFalse(s.isActive)
        assertEquals(0L, s.positionMs)
        assertEquals(linkMark, repo.streamLinkCalls.size)
        assertEquals("unload", low.calls.last())
    }

    @Test
    fun `EN52 jumpTo na biezacy indeks w pauzie wznawia, nie od 0`() = runTest {
        val e = paused(listOf(a, b), start = 0, positionMs = 7_000)
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        e.jumpTo(0)
        runCurrent()
        assertEquals(listOf("play"), low.calls.drop(lowMark))
        assertEquals(linkMark, repo.streamLinkCalls.size)
        assertEquals(0, e.s().queue.index)
    }

    @Test
    fun `EN52 jumpTo na biezacy indeks po restore pobiera link od zapamietanej pozycji`() = runTest {
        val e = engine(Persisted(QueueState(listOf(a, b), 1), positionMs = 42_000))
        repo.streamLinkResponses.enqueue(link("u1"))
        e.jumpTo(1)
        runCurrent()
        assertEquals(listOf(b.id), repo.streamLinkCalls)
        assertEquals(listOf("load(u1,42000,true)"), low.loads())
    }

    @Test
    fun `EN52 jumpTo na biezacy indeks podczas grania nie startuje od nowa`() = runTest {
        val e = playing(listOf(a, b))
        val lowMark = low.calls.size
        val linkMark = repo.streamLinkCalls.size
        e.jumpTo(0)
        runCurrent()
        assertFalse(low.calls.drop(lowMark).any { it.startsWith("load(") || it.startsWith("seekTo") })
        assertEquals(linkMark, repo.streamLinkCalls.size)
        assertEquals(PlaybackStatus.Playing, e.s().status)
    }

    @Test
    fun `EN53 zdarzenia starego zrodla podczas pobierania linku nowego sa ignorowane`() = runTest {
        val e = playing(listOf(a, b, c))
        val gate = repo.streamLinkResponses.enqueueGate()
        e.next()
        runCurrent()
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)

        val afterNext = QueueState(listOf(a, b, c), 1)
        assertEquals(afterNext, e.s().queue)

        low.emitEnded() // koniec a — nie dotyczy b
        runCurrent()
        assertEquals(afterNext, e.s().queue)
        low.emitError()
        runCurrent()
        assertEquals(listOf(a.id, b.id), repo.streamLinkCalls)
        assertEquals(afterNext, e.s().queue)
        assertNull(e.s().notice)
        assertTrue(e.s().isPreparing)

        gate.complete(link("ub"))
        runCurrent()
        assertEquals("load(ub,0,true)", low.loads().last())
        assertEquals(afterNext, e.s().queue)
    }

    @Test
    fun `EN53 zdarzenia po next w pauzie (bez wczytanego linku) sa ignorowane`() = runTest {
        val e = paused(listOf(a, b, c))
        e.next()
        runCurrent()
        val linkMark = repo.streamLinkCalls.size

        val afterNext = QueueState(listOf(a, b, c), 1)

        low.emitEnded()
        runCurrent()
        var s = e.s()
        assertEquals(afterNext, s.queue)
        assertEquals(PlaybackStatus.Paused, s.status)

        low.emitError()
        runCurrent()
        s = e.s()
        assertEquals(linkMark, repo.streamLinkCalls.size)
        assertNull(s.notice)
        assertEquals(PlaybackStatus.Paused, s.status)
        assertEquals(afterNext, s.queue)
    }

    @Test
    fun `EN54 status w trakcie pobierania linku i po load`() = runTest {
        val e = engine()
        val gate = repo.streamLinkResponses.enqueueGate()
        e.playList(listOf(a, b), 0)
        runCurrent()
        var s = e.s()
        assertEquals(PlaybackStatus.Paused, s.status)
        assertTrue(s.isPreparing)
        assertTrue(s.isActive)

        gate.complete(link("u1"))
        runCurrent()
        s = e.s()
        assertEquals(listOf("load(u1,0,true)"), low.loads())
        assertFalse(s.isPreparing)
        assertEquals(PlaybackStatus.Buffering, s.status)
        assertTrue(s.isActive)

        low.emitPlaying()
        runCurrent()
        assertEquals(PlaybackStatus.Playing, e.s().status)
    }

    @Test
    fun `EN55 komenda przed zakonczeniem restore wygrywa`() = runTest {
        store.persisted = Persisted(QueueState(listOf(a, b), 1), 42_000, 1f, src, listOf(b.uid))
        val gate = CompletableDeferred<Unit>()
        store.loadGate = gate
        val e = PlaybackEngine(low, repo, store, FakeErrorTranslator(), clock, backgroundScope)
        val restoring = launch { e.restore() }
        runCurrent()
        assertTrue("restore czeka na odczyt magazynu", restoring.isActive)

        repo.streamLinkResponses.enqueue(link("uc"))
        e.playList(listOf(c, d), 0)
        runCurrent()

        gate.complete(Unit)
        runCurrent()
        restoring.join()
        val s = e.s()
        assertEquals(QueueState(listOf(c, d), 0), s.queue)
        assertNull(s.source)
        assertEquals(emptySet<String>(), s.manual)
        assertEquals(listOf(c.id), repo.streamLinkCalls)
        assertEquals(listOf("load(uc,0,true)"), low.loads())
        assertTrue(s.isActive)
        assertEquals(QueueState(listOf(c, d), 0), store.saves.last().queue)
    }

    @Test
    fun `EN56 seekTo bez wczytanego linku zapisuje stan`() = runTest {
        val q = QueueState(listOf(a, b), 0)
        val e = engine(Persisted(q, positionMs = 42_000, source = src))
        val mark = store.saves.size
        e.seekTo(10_000)
        runCurrent()
        assertTrue("oczekiwano zapisu po seekTo", store.saves.size > mark)
        val saved = store.saves.last()
        assertEquals(10_000L, saved.positionMs)
        assertEquals(q, saved.queue)
        assertEquals(src, saved.source)
        assertEquals(10_000L, e.s().positionMs)
    }

    @Test
    fun `EN56 zapisy to migawki wykonywane po kolei, bez debounce`() = runTest {
        val e = playing(listOf(a, b))
        val mark = store.saves.size
        e.enqueue(x)
        e.enqueue(y)
        runCurrent()
        val queues = store.saves.drop(mark).map { it.queue.items }
        val afterX = queues.indexOf(listOf(a, x, b))
        val afterY = queues.indexOf(listOf(a, x, y, b))
        assertTrue("brak migawki po enqueue(x): $queues", afterX >= 0)
        assertTrue("brak migawki po enqueue(y): $queues", afterY > afterX)
        assertEquals(listOf(a, x, y, b), store.saves.last().queue.items)
        assertEquals(listOf(x.uid, y.uid), store.saves.last().manual)
        assertEquals(e.s().queue, store.saves.last().queue)
    }
}
