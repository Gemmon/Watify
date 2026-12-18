package app.watify.ui.player

import app.watify.data.tracks.Track
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueState
import app.watify.player.queue.QueueTrack
import app.watify.ui.testing.FakeMusicPlayer
import app.watify.ui.testing.FakeMusicPlayer.Call
import app.watify.ui.testing.MainDispatcherRule
import app.watify.ui.testing.collectAll
import app.watify.ui.testing.qt
import app.watify.ui.testing.rec
import app.watify.player.queue.ListenSource
import app.watify.data.playlists.PlaylistEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** PV1–PV4, PV5', PV5a, PV6, PV7 (29.11), LQ1–LQ3, PQ1–PQ3, AQ1–AQ2 i RT1–RT7 (etap 7) w docs/mobile-spec.md. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val a = qt("a")
    private val b = qt("b")
    private val c = qt("c")
    private val d = qt("d")

    private val player = FakeMusicPlayer()

    private fun vm() = PlayerViewModel(player)

    /** Wspólne pola utworu z nagrania (bez uid). */
    private fun QueueTrack.fromTrack(r: Track) {
        assertEquals(r.id, id)
        assertEquals(r.title, title)
        assertEquals(r.ownerId, ownerId)
        assertEquals(r.authorName, ownerName)
        assertEquals(r.durationSeconds, durationSeconds)
    }

    // --- PV1–PV4: queueSections ---

    @Test
    fun `PV1' queueSections dzieli kolejke na sekcje`() {
        val s = queueSections(PlayerUiState(queue = QueueState(listOf(a, b, c, d), 1), manual = setOf(c.uid)))
        assertEquals(QueueRow(1, b, false), s.current)
        assertEquals(listOf(QueueRow(2, c, true), QueueRow(3, d, false)), s.upcoming)
        assertEquals(listOf(QueueRow(0, a, false)), s.played)
        assertEquals(1, s.manualCount)
    }

    @Test
    fun `PV1' manualCount liczy tylko nadchodzace - bez biezacego i historii`() {
        val s = queueSections(
            PlayerUiState(queue = QueueState(listOf(a, b, c), 1), manual = setOf(a.uid, b.uid, c.uid)),
        )
        assertEquals(QueueRow(1, b, true), s.current)
        assertEquals(listOf(QueueRow(0, a, true)), s.played)
        assertEquals(listOf(QueueRow(2, c, true)), s.upcoming)
        assertEquals(1, s.manualCount)

        val only = queueSections(PlayerUiState(queue = QueueState(listOf(a, b), 0), manual = setOf(a.uid)))
        assertEquals(true, only.current?.isManual)
        assertEquals(0, only.manualCount)

        // Same ręczne w historii → 0.
        val history = queueSections(
            PlayerUiState(queue = QueueState(listOf(a, b, c, d), 2), manual = setOf(a.uid, b.uid)),
        )
        assertEquals(listOf(QueueRow(0, a, true), QueueRow(1, b, true)), history.played)
        assertEquals(0, history.manualCount)
    }

    @Test
    fun `PV1' manualCount bez biezacego liczy wszystkie pozycje`() {
        val s = queueSections(PlayerUiState(queue = QueueState(listOf(a, b, c), -1), manual = setOf(a.uid, c.uid)))
        assertNull(s.current)
        assertEquals(listOf(QueueRow(0, a, true), QueueRow(1, b, false), QueueRow(2, c, true)), s.upcoming)
        assertEquals(2, s.manualCount)
    }

    @Test
    fun `PV3 bez biezacego wszystko w upcoming`() {
        val s = queueSections(PlayerUiState(queue = QueueState(listOf(a, b), -1)))
        assertNull(s.current)
        assertEquals(listOf(QueueRow(0, a, false), QueueRow(1, b, false)), s.upcoming)
        assertEquals(emptyList<QueueRow>(), s.played)
        assertEquals(0, s.manualCount)
    }

    @Test
    fun `PV4 pusty stan`() {
        assertEquals(QueueSections(null, emptyList(), emptyList(), 0), queueSections(PlayerUiState()))
    }

    // --- state / sections w VM ---

    @Test
    fun `PV6 state odzwierciedla player state, sections z queueSections`() = runTest {
        val vm = vm()
        collectAll(vm.state)
        collectAll(vm.sections)
        val st = PlayerUiState(
            queue = QueueState(listOf(a, b, c), 0),
            manual = setOf(b.uid),
            status = PlaybackStatus.Playing,
            positionMs = 1_500,
        )
        player.state.value = st
        advanceUntilIdle()
        assertEquals(st, vm.state.value)
        assertEquals(queueSections(st), vm.sections.value)
    }

    @Test
    fun `removeTrack takes out every entry of a deleted track, from the end`() = runTest {
        player.state.value = PlayerUiState(queue = QueueState(listOf(a, b, a.copy(uid = "a-again"), c), 2))
        vm().removeTrack(a.id)
        assertEquals(listOf(FakeMusicPlayer.Call.RemoveAt(2), FakeMusicPlayer.Call.RemoveAt(0)), player.calls)
    }

    // --- LQ1–LQ3 ---

    @Test
    fun `LQ1 playFromList gra wszystkie wczytane elementy od indeksu`() = runTest {
        val items = listOf(rec("r1"), rec("r2", title = "Drugi"), rec("r3", ownerId = "o3"))
        vm().playFromList(items, 2, "browse")
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlayList
        assertEquals(2, call.start)
        assertNull(call.source)
        assertEquals(items.size, call.tracks.size)
        call.tracks.zip(items).forEach { (t, r) -> t.fromTrack(r) }
        assertEquals(items.size, call.tracks.map { it.uid }.toSet().size)
    }

    @Test
    fun `LQ2 pusta lista albo indeks poza zakresem nic nie robi`() = runTest {
        val vm = vm()
        vm.playFromList(emptyList(), 0, "browse")
        vm.playFromList(listOf(rec("r1"), rec("r2")), 2, "browse")
        vm.playFromList(listOf(rec("r1"), rec("r2")), -1, "browse")
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `LQ3 enqueue przekazuje utwor z nagrania`() = runTest {
        val r = rec("r5", title = "Piąty")
        vm().enqueue(r, "browse")
        advanceUntilIdle()
        val call = player.calls.single() as Call.Enqueue
        call.track.fromTrack(r)
    }

    // --- Playlists: positions may skip numbers, the start index counts in the entries (Y1) ---

    private val entries = listOf(PlaylistEntry(0, rec("r1")), PlaylistEntry(4, rec("r2")))

    @Test
    fun `playPlaylist starts with the first entry`() = runTest {
        vm().playPlaylist("p7", entries)
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlayList
        assertEquals(listOf("r1", "r2"), call.tracks.map { it.id })
        assertEquals(0, call.start)
        assertEquals(QueueSource.Playlist("p7"), call.source)
        assertEquals(setOf(ListenSource.PLAYLIST), call.tracks.map { it.listenSource }.toSet())
        call.tracks[0].fromTrack(entries[0].track)
    }

    @Test
    fun `playPlaylist starts with the chosen entry`() = runTest {
        vm().playPlaylist("p7", entries, 1)
        advanceUntilIdle()
        assertEquals(1, (player.calls.single() as Call.PlayList).start)
    }

    @Test
    fun `playPlaylist does nothing for a position that is no index`() = runTest {
        val vm = vm()
        vm.playPlaylist("p7", entries, 4)
        vm.playPlaylist("p7", emptyList())
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `onPlaylistItemAdded hands over the track`() = runTest {
        val track = rec("r9", title = "New")
        vm().onPlaylistItemAdded("p7", track)
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlaylistItemsAdded
        assertEquals("p7", call.playlistId)
        call.tracks.single().fromTrack(track)
    }

    // --- PV5', PV5a, PV7 (29.11): przyciski kolejki tylko przy nadchodzących ---

    private val e = qt("e")

    /** Ustawia stan playera, tworzy VM (z subskrypcją `state`), wykonuje [actions] i zwraca wywołania playera. */
    private fun TestScope.callsFor(queue: QueueState, actions: PlayerViewModel.() -> Unit): List<Call> {
        player.state.value = PlayerUiState(queue = queue, status = PlaybackStatus.Playing)
        val vm = vm()
        collectAll(vm.state)
        advanceUntilIdle()
        player.calls.clear()
        vm.actions()
        advanceUntilIdle()
        return player.calls.toList()
    }

    /** [a,b,c,d,e], bieżący c (2): historia 0–1, nadchodzące 3–4. */
    private val middle = QueueState(listOf(a, b, c, d, e), 2)

    @Test
    fun `PV5' moveUp biezacy w srodku - tylko nadchodzaca nie pierwsza`() = runTest {
        assertEquals(listOf(Call.Move(4, 3)), callsFor(middle) { moveUp(4) })
    }

    @Test
    fun `PV5' moveUp na pierwszej nadchodzacej, biezacym i historii nic nie robi`() = runTest {
        assertEquals(emptyList<Call>(), callsFor(middle) { moveUp(3); moveUp(2); moveUp(1); moveUp(0) })
    }

    @Test
    fun `PV5a moveDown biezacy w srodku - tylko nadchodzaca nie ostatnia`() = runTest {
        assertEquals(listOf(Call.Move(3, 4)), callsFor(middle) { moveDown(3) })
    }

    @Test
    fun `PV5a moveDown na ostatniej nadchodzacej, biezacym i historii nic nie robi`() = runTest {
        assertEquals(emptyList<Call>(), callsFor(middle) { moveDown(4); moveDown(2); moveDown(1); moveDown(0) })
    }

    @Test
    fun `PV7 removeAt na nadchodzacych przekazany do playera`() = runTest {
        assertEquals(listOf(Call.RemoveAt(4), Call.RemoveAt(3)), callsFor(middle) { removeAt(4); removeAt(3) })
    }

    @Test
    fun `PV7 removeAt na biezacym i historii nic nie robi`() = runTest {
        assertEquals(emptyList<Call>(), callsFor(middle) { removeAt(2); removeAt(1); removeAt(0) })
    }

    @Test
    fun `a dragged track takes the place of another upcoming one`() = runTest {
        val queue = QueueState(listOf(a, b, c, d, e), 1)
        assertEquals(
            listOf(Call.Move(4, 2), Call.Move(2, 4)),
            callsFor(queue) { moveTo(e.uid, c.uid); moveTo(c.uid, e.uid) },
        )
    }

    @Test
    fun `a drag changes nothing when a track is gone, plays now or has played`() = runTest {
        assertEquals(
            emptyList<Call>(),
            callsFor(middle) {
                moveTo(d.uid, d.uid)
                moveTo(d.uid, c.uid)
                moveTo(a.uid, e.uid)
                moveTo("gone", e.uid)
                moveTo(e.uid, "gone")
            },
        )
    }

    private val noCurrent = QueueState(listOf(a, b, c), -1)

    @Test
    fun `PV5' moveUp przy index -1 - od drugiej pozycji`() = runTest {
        assertEquals(
            listOf(Call.Move(1, 0), Call.Move(2, 1)),
            callsFor(noCurrent) { moveUp(0); moveUp(1); moveUp(2) },
        )
    }

    @Test
    fun `PV5a moveDown przy index -1 - do przedostatniej pozycji`() = runTest {
        assertEquals(
            listOf(Call.Move(0, 1), Call.Move(1, 2)),
            callsFor(noCurrent) { moveDown(0); moveDown(1); moveDown(2) },
        )
    }

    @Test
    fun `PV7 removeAt przy index -1 - kazda pozycja jest nadchodzaca`() = runTest {
        assertEquals(
            listOf(Call.RemoveAt(0), Call.RemoveAt(2), Call.RemoveAt(1)),
            callsFor(noCurrent) { removeAt(0); removeAt(2); removeAt(1) },
        )
    }

    @Test
    fun `PV5' PV5a PV7 biezacy pierwszy - nadchodzace od 1`() = runTest {
        // [a,b,c], bieżący a (0): nadchodzące 1–2.
        assertEquals(
            listOf(Call.Move(2, 1), Call.Move(1, 2), Call.RemoveAt(1)),
            callsFor(QueueState(listOf(a, b, c), 0)) {
                moveUp(1) // pierwsza nadchodząca — nic
                moveUp(2)
                moveDown(0) // bieżący — nic
                moveDown(1)
                moveDown(2) // ostatnia — nic
                removeAt(0) // bieżący — nic
                removeAt(1)
            },
        )
    }

    @Test
    fun `PV5' PV5a PV7 biezacy ostatni - brak nadchodzacych, nic nie robi`() = runTest {
        assertEquals(
            emptyList<Call>(),
            callsFor(QueueState(listOf(a, b, c), 2)) {
                moveUp(2); moveUp(1); moveDown(2); moveDown(1); moveDown(0)
                removeAt(2); removeAt(1); removeAt(0)
            },
        )
    }

    @Test
    fun `PV5' PV5a jedyna nadchodzaca nie przesuwa sie, ale da sie ja usunac`() = runTest {
        // [a,b], bieżący a: jedyna nadchodząca b jest jednocześnie pierwszą i ostatnią.
        assertEquals(
            listOf(Call.RemoveAt(1)),
            callsFor(QueueState(listOf(a, b), 0)) { moveUp(1); moveDown(1); removeAt(1) },
        )
    }

    @Test
    fun `PV5' PV5a pusta kolejka - moveUp(0) i moveDown(0) nic nie robia`() = runTest {
        assertEquals(emptyList<Call>(), callsFor(QueueState(emptyList(), -1)) { moveUp(0); moveDown(0) })
    }

    @Test
    fun `PV5' PV5a PV7 granica liczona z aktualnego stanu playera`() = runTest {
        player.state.value = PlayerUiState(queue = QueueState(listOf(a, b, c, d), 0))
        val vm = vm()
        collectAll(vm.state)
        advanceUntilIdle()
        // Bieżący przechodzi na c (2): 1 staje się historią, 3 jedyną nadchodzącą.
        player.state.value = PlayerUiState(queue = QueueState(listOf(a, b, c, d), 2))
        advanceUntilIdle()
        player.calls.clear()
        vm.moveUp(2)
        vm.moveDown(1)
        vm.removeAt(1)
        vm.moveDown(2)
        vm.moveUp(3)
        vm.removeAt(3)
        advanceUntilIdle()
        assertEquals(listOf(Call.RemoveAt(3)), player.calls)
    }

    @Test
    fun `PV6 akcje przekazane 1 do 1`() = runTest {
        player.state.value = PlayerUiState(queue = QueueState(listOf(a, b, c), 1))
        val vm = vm()
        advanceUntilIdle()
        vm.togglePlayPause()
        vm.next()
        vm.previous()
        vm.seekTo(12_345)
        vm.jumpTo(2)
        vm.removeAt(2) // nadchodząca; historia/bieżący — PV7
        vm.clearManual()
        vm.dismissNotice()
        advanceUntilIdle()
        assertEquals(
            listOf(
                Call.TogglePlayPause, Call.Next, Call.Previous, Call.SeekTo(12_345), Call.JumpTo(2),
                Call.RemoveAt(2), Call.ClearManual, Call.DismissNotice,
            ),
            player.calls,
        )
    }

    // --- RT1–RT7 (etap 7) ---

    /** Rejestr wywołań `openPlayer`. */
    private val opened = mutableListOf<String>()
    private val open: (String) -> Unit = { opened += it }

    /** Stan playera z bieżącym utworem o id `r$name` (qt). */
    private fun currentIs(name: String) =
        PlayerUiState(queue = QueueState(listOf(qt("x"), qt(name)), 1), status = PlaybackStatus.Playing)

    @Test
    fun `RT1 rowTap ten sam id otwiera odtwarzacz`() {
        assertEquals(RowTap.OpenPlayer, rowTap("r1", "r1"))
    }

    @Test
    fun `RT1 rowTap inny id albo brak biezacego gra`() {
        assertEquals(RowTap.Play, rowTap("r2", "r1"))
        assertEquals(RowTap.Play, rowTap(null, "r1"))
    }

    private val rows = listOf(rec("r1"), rec("r2", title = "Drugi"), rec("r3", ownerId = "o3"))

    @Test
    fun `RT2 onRowTap gdy wiersz nie jest biezacy gra liste od indeksu`() = runTest {
        player.state.value = currentIs("1")
        vm().onRowTap(rows, 2, "browse", open)
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlayList
        assertEquals(2, call.start)
        assertNull(call.source)
        assertEquals(rows.size, call.tracks.size)
        call.tracks.zip(rows).forEach { (t, r) -> t.fromTrack(r) }
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `RT2 onRowTap bez biezacego gra liste od indeksu`() = runTest {
        vm().onRowTap(rows, 0, "browse", open)
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlayList
        assertEquals(0, call.start)
        assertNull(call.source)
        assertEquals(listOf("r1", "r2", "r3"), call.tracks.map { it.id })
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `RT2 onRowTap daje to samo co playFromList`() = runTest {
        player.state.value = currentIs("9")
        val vm = vm()
        vm.onRowTap(rows, 1, "browse", open)
        vm.playFromList(rows, 1, "browse")
        advanceUntilIdle()
        val (tap, direct) = player.calls.map { it as Call.PlayList }
        assertEquals(direct.start, tap.start)
        assertEquals(direct.source, tap.source)
        // uid mogą się różnić między wywołaniami — porównujemy pozostałe pola.
        assertEquals(direct.tracks.map { it.copy(uid = "") }, tap.tracks.map { it.copy(uid = "") })
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `RT3 onRowTap na biezacym otwiera odtwarzacz bez wywolan playera`() = runTest {
        player.state.value = currentIs("2")
        vm().onRowTap(rows, 1, "browse", open)
        advanceUntilIdle()
        assertEquals(listOf("r2"), opened)
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `RT3 onRowTap na biezacym takze gdy jest wstrzymany`() = runTest {
        // Interpretacja: RT3 zależy tylko od state.current.id, nie od statusu odtwarzania.
        player.state.value = currentIs("2").copy(status = PlaybackStatus.Paused)
        vm().onRowTap(rows, 1, "browse", open)
        advanceUntilIdle()
        assertEquals(listOf("r2"), opened)
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `RT4 onRowTap z indeksem poza zakresem nic nie robi`() = runTest {
        player.state.value = currentIs("1")
        val vm = vm()
        vm.onRowTap(rows, 3, "browse", open)
        vm.onRowTap(rows, -1, "browse", open)
        vm.onRowTap(emptyList(), 0, "browse", open)
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `onPlaylistEntryTap plays the playlist from that entry`() = runTest {
        player.state.value = currentIs("1")
        vm().onPlaylistEntryTap("p7", entries, 1, open)
        advanceUntilIdle()
        val call = player.calls.single() as Call.PlayList
        assertEquals(listOf("r1", "r2"), call.tracks.map { it.id })
        assertEquals(1, call.start)
        assertEquals(QueueSource.Playlist("p7"), call.source)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `onPlaylistEntryTap on the current track opens the player, whatever it is played from`() = runTest {
        player.state.value = currentIs("1").copy(source = QueueSource.Playlist("other"))
        vm().onPlaylistEntryTap("p7", entries, 0, open)
        advanceUntilIdle()
        assertEquals(listOf("r1"), opened)
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `onPlaylistEntryTap does nothing outside of the entries`() = runTest {
        val vm = vm()
        vm.onPlaylistEntryTap("p7", entries, 2, open)
        vm.onPlaylistEntryTap("p7", entries, -1, open)
        vm.onPlaylistEntryTap("p7", emptyList(), 0, open)
        advanceUntilIdle()
        assertTrue(player.calls.isEmpty())
        assertTrue(opened.isEmpty())
    }
}
