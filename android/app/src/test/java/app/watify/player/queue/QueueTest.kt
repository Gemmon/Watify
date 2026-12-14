package app.watify.player.queue

import app.watify.ui.testing.qt
import app.watify.ui.testing.rec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QM1–QM21 (bez Q5) w docs/mobile-spec.md; zachowania z sekcji Q docs/player-spec.md.
 * QM19', QM22, QM23 (z poprawką 29.11), QM23d — „Zmiany po uwagach (29.11)” (etap 7).
 */
class QueueTest {

    private val a = qt("a")
    private val b = qt("b")
    private val c = qt("c")
    private val d = qt("d")
    private val e = qt("e")
    private val x = qt("x")
    private val y = qt("y")

    private fun q(index: Int, vararg items: QueueTrack) = QueueState(items.toList(), index)

    // --- QM1 trackFrom ---

    @Test
    fun `QM1 trackFrom kopiuje pola nagrania i uid z argumentu`() {
        val r = rec("r1", title = "Piosenka", ownerId = "own1").copy(authorName = "Ala", durationSeconds = 12.5)
        val t = trackFrom(r, uid = "U1")
        assertEquals(QueueTrack("U1", "r1", "Piosenka", "own1", "Ala", 12.5), t)
    }

    @Test
    fun `QM1 trackFrom bez uid nadaje rozne uid`() {
        val r = rec("r1")
        val t1 = trackFrom(r)
        val t2 = trackFrom(r)
        assertNotEquals(t1.uid, t2.uid)
        assertEquals(t1.copy(uid = ""), t2.copy(uid = ""))
        assertTrue(t1.uid.isNotEmpty())
    }

    // --- QM2 current ---

    @Test
    fun `QM2 current`() {
        assertEquals(b, current(q(1, a, b, c)))
        assertEquals(a, current(q(0, a, b, c)))
        assertNull(current(q(-1, a, b)))
        assertNull(current(q(2, a, b)))
        assertNull(current(q(-5, a, b)))
        assertNull(current(EMPTY_QUEUE))
    }

    // --- QM3 playList ---

    @Test
    fun `QM3 playList zastepuje kolejke`() {
        assertEquals(q(1, a, b, c), playList(listOf(a, b, c), 1))
        assertEquals(q(0, a, b, c), playList(listOf(a, b, c), 0))
    }

    @Test
    fun `QM3 playList pusta lista daje EMPTY_QUEUE`() {
        assertEquals(EMPTY_QUEUE, playList(emptyList(), 0))
        assertEquals(EMPTY_QUEUE, playList(emptyList(), 3))
    }

    @Test
    fun `QM3 playList start poza zakresem przyciety`() {
        assertEquals(q(2, a, b, c), playList(listOf(a, b, c), 10))
        assertEquals(q(0, a, b, c), playList(listOf(a, b, c), -3))
    }

    // --- QM4 playNow ---

    @Test
    fun `QM4 playNow wstawia za biezacym i ustawia go jako biezacy`() {
        assertEquals(q(2, a, b, x, c), playNow(q(1, a, b, c), x))
        assertEquals(q(3, a, b, c, x), playNow(q(2, a, b, c), x))
    }

    @Test
    fun `QM4 playNow tego samego nagrania co biezace - ta sama referencja`() {
        val s = q(1, a, b, c)
        assertSame(s, playNow(s, b))
        assertSame(s, playNow(s, b.copy(uid = "inny-uid")))
    }

    @Test
    fun `QM4 playNow na pustej kolejce`() {
        assertEquals(q(0, x), playNow(EMPTY_QUEUE, x))
    }

    // --- QM6 enqueue ---

    @Test
    fun `QM6 enqueue dopisuje na koniec, biezacy bez zmian`() {
        assertEquals(q(1, a, b, c, x), enqueue(q(1, a, b, c), x))
        assertEquals(q(-1, a, x), enqueue(q(-1, a), x))
    }

    @Test
    fun `QM6 enqueue na pustej kolejce zostawia index -1`() {
        assertEquals(q(-1, x), enqueue(EMPTY_QUEUE, x))
    }

    // --- QM7 jumpTo ---

    @Test
    fun `QM7 jumpTo ustawia index`() {
        assertEquals(q(2, a, b, c), jumpTo(q(0, a, b, c), 2))
        assertEquals(q(0, a, b, c), jumpTo(q(-1, a, b, c), 0))
    }

    @Test
    fun `QM7 jumpTo poza zakresem - ta sama referencja`() {
        val s = q(1, a, b, c)
        assertSame(s, jumpTo(s, 3))
        assertSame(s, jumpTo(s, -1))
        assertSame(EMPTY_QUEUE, jumpTo(EMPTY_QUEUE, 0))
    }

    // --- QM8 next ---

    @Test
    fun `QM8 next`() {
        assertEquals(q(2, a, b, c), next(q(1, a, b, c)))
        assertNull(next(q(2, a, b, c)))
        assertNull(next(EMPTY_QUEUE))
        assertEquals(q(0, a, b), next(q(-1, a, b)))
    }

    // --- QM9 prev ---

    @Test
    fun `QM9 prev`() {
        assertEquals(q(0, a, b, c), prev(q(1, a, b, c)))
        assertNull(prev(q(0, a, b, c)))
        assertNull(prev(q(-1, a, b)))
        assertNull(prev(EMPTY_QUEUE))
    }

    // --- QM10 shouldRestart ---

    @Test
    fun `QM10 shouldRestart`() {
        assertEquals(3_000L, RESTART_THRESHOLD_MS)
        assertFalse(shouldRestart(0))
        assertFalse(shouldRestart(3_000))
        assertTrue(shouldRestart(3_001))
        assertTrue(shouldRestart(60_000))
    }

    // --- QM11 afterEnded ---

    @Test
    fun `QM11 afterEnded jak next`() {
        assertEquals(q(2, a, b, c), afterEnded(q(1, a, b, c)))
        assertNull(afterEnded(q(2, a, b, c)))
        assertNull(afterEnded(EMPTY_QUEUE))
        assertEquals(q(0, a, b), afterEnded(q(-1, a, b)))
    }

    // --- QM12 removeAt ---

    @Test
    fun `QM12 removeAt przed biezacym zmniejsza index`() {
        assertEquals(q(1, b, c, d), removeAt(q(2, a, b, c, d), 0))
    }

    @Test
    fun `QM12 removeAt za biezacym nie zmienia indexu`() {
        assertEquals(q(1, a, b, d), removeAt(q(1, a, b, c, d), 2))
    }

    @Test
    fun `QM12 removeAt biezacego - biezacym zostaje dawny nastepny`() {
        assertEquals(q(1, a, c, d), removeAt(q(1, a, b, c, d), 1))
    }

    @Test
    fun `QM12 removeAt biezacego ostatniego - index na nowy ostatni`() {
        assertEquals(q(1, a, b), removeAt(q(2, a, b, c), 2))
    }

    @Test
    fun `QM12 removeAt jedynego elementu daje EMPTY_QUEUE`() {
        assertEquals(EMPTY_QUEUE, removeAt(q(0, a), 0))
        assertEquals(EMPTY_QUEUE, removeAt(q(-1, a), 0))
    }

    @Test
    fun `QM12 removeAt bez biezacego zostawia -1`() {
        assertEquals(q(-1, a, c), removeAt(q(-1, a, b, c), 1))
    }

    @Test
    fun `QM12 removeAt poza zakresem - ta sama referencja`() {
        val s = q(1, a, b, c)
        assertSame(s, removeAt(s, 3))
        assertSame(s, removeAt(s, -1))
        assertSame(EMPTY_QUEUE, removeAt(EMPTY_QUEUE, 0))
    }

    // --- QM13 moveItem ---

    @Test
    fun `QM13 moveItem semantyka splice, biezacy zostaje biezacym`() {
        val s = q(1, a, b, c, d) // bieżący b
        assertEquals(q(0, b, c, d, a), moveItem(s, 0, 3))
        assertEquals(q(2, d, a, b, c), moveItem(s, 3, 0))
        assertEquals(q(3, a, c, d, b), moveItem(s, 1, 3))
        assertEquals(q(0, b, a, c, d), moveItem(s, 1, 0))
        assertEquals(q(2, c, a, b, d), moveItem(s, 2, 0))
        assertEquals(q(1, a, b, d, c), moveItem(s, 2, 3))
    }

    @Test
    fun `QM13 moveItem bez biezacego zostawia -1`() {
        assertEquals(q(-1, b, a, c), moveItem(q(-1, a, b, c), 0, 1))
    }

    @Test
    fun `QM13 moveItem zle indeksy albo from == to - ta sama referencja`() {
        val s = q(1, a, b, c)
        assertSame(s, moveItem(s, 1, 1))
        assertSame(s, moveItem(s, -1, 0))
        assertSame(s, moveItem(s, 0, 3))
        assertSame(s, moveItem(s, 3, 0))
        assertSame(s, moveItem(s, 0, -1))
    }

    // --- QM14 clear ---

    @Test
    fun `QM14 clear`() {
        assertEquals(EMPTY_QUEUE, clear())
        assertEquals(QueueState(emptyList(), -1), EMPTY_QUEUE)
    }

    // --- QM16 rozstrzygnięcia ---

    @Test
    fun `QM16 niepusta kolejka z index -1 - playNow wstawia na poczatek i ustawia 0`() {
        assertEquals(q(0, x, a, b), playNow(q(-1, a, b), x))
    }

    @Test
    fun `QM16 index spoza zakresu w stanie wejsciowym traktowany jak -1`() {
        val s = q(5, a, b)
        assertNull(current(s))
        assertEquals(q(0, x, a, b), playNow(s, x))
        assertEquals(q(0, a, b), next(s))
        assertNull(prev(s))
    }

    @Test
    fun `QM16 bez zmian to ta sama referencja`() {
        val s = q(1, a, b, c)
        assertSame(s, playNow(s, b))
        assertSame(s, jumpTo(s, 9))
        assertSame(s, removeAt(s, 9))
        assertSame(s, moveItem(s, 2, 2))
        assertSame(s, enqueueAll(s, emptyList()))
        assertSame(s, clearManual(s, emptySet()))
    }

    // --- QM17 enqueueAll ---

    @Test
    fun `QM17 enqueueAll dopisuje w kolejnosci, biezacy bez zmian`() {
        assertEquals(q(1, a, b, x, y), enqueueAll(q(1, a, b), listOf(x, y)))
        assertEquals(q(-1, x, y), enqueueAll(EMPTY_QUEUE, listOf(x, y)))
    }

    @Test
    fun `QM17 enqueueAll pustej listy - ta sama referencja`() {
        val s = q(0, a, b)
        assertSame(s, enqueueAll(s, emptyList()))
    }

    // --- QM19' clearManual (zmiany 29.11: tylko nadchodzące) ---

    @Test
    fun `QM19' clearManual usuwa reczne tylko z nadchodzacych`() {
        val s = q(1, a, b, c, d, e)
        val manual = setOf(b.uid, c.uid, e.uid)
        assertEquals(q(1, a, b, d), clearManual(s, manual))
    }

    @Test
    fun `QM19' clearManual zostawia historie i biezacy`() {
        // Bieżący c (index 2); a i b w historii — ręczne a zostaje.
        val s = q(2, a, b, c, d, e)
        val manual = setOf(a.uid, c.uid, d.uid)
        assertEquals(q(2, a, b, c, e), clearManual(s, manual))
    }

    @Test
    fun `QM19' clearManual same reczne w historii i biezacy - ta sama referencja`() {
        val s = q(2, c, a, b) // bieżący b, c w historii
        assertSame(s, clearManual(s, setOf(c.uid)))
        assertSame(s, clearManual(s, setOf(c.uid, a.uid, b.uid)))
    }

    @Test
    fun `QM19' clearManual biezacy zostaje biezacym`() {
        val s = q(1, a, b, x, c, y)
        val r = clearManual(s, setOf(a.uid, b.uid, x.uid, y.uid))
        assertEquals(q(1, a, b, c), r)
        assertEquals(b.uid, current(r)?.uid)
    }

    @Test
    fun `QM19' clearManual bez biezacego - wszystkie pozycje nadchodzace`() {
        assertEquals(q(-1, b, c), clearManual(q(-1, a, b, c), setOf(a.uid)))
        assertEquals(q(-1, a), clearManual(q(-1, a, b, c), setOf(b.uid, c.uid)))
    }

    @Test
    fun `QM19' clearManual nic do usuniecia - ta sama referencja`() {
        val s = q(1, a, b, c)
        assertSame(s, clearManual(s, emptySet()))
        assertSame(s, clearManual(s, setOf(b.uid)))
        assertSame(s, clearManual(s, setOf(a.uid)))
        assertSame(s, clearManual(s, setOf("nie-ma-takiego")))
        assertSame(EMPTY_QUEUE, clearManual(EMPTY_QUEUE, setOf(a.uid)))
    }

    @Test
    fun `QM19' clearManual gdy nic nie zostaje daje EMPTY_QUEUE`() {
        assertEquals(EMPTY_QUEUE, clearManual(q(-1, a, b), setOf(a.uid, b.uid)))
    }

    // --- QM22 skipCurrent ---

    @Test
    fun `QM22 skipCurrent na pierwszym - biezacym zostaje nastepny`() {
        assertEquals(q(0, b, c), skipCurrent(q(0, a, b, c)))
    }

    @Test
    fun `QM22a skipCurrent w srodku - historia zostaje, biezacym nastepny`() {
        assertEquals(q(1, a, c), skipCurrent(q(1, a, b, c)))
    }

    @Test
    fun `QM22b skipCurrent na ostatnim, bez biezacego albo na pustej - null`() {
        assertNull(skipCurrent(q(2, a, b, c)))
        assertNull(skipCurrent(q(0, a)))
        assertNull(skipCurrent(q(-1, a, b, c)))
        assertNull(skipCurrent(EMPTY_QUEUE))
    }

    // --- QM23 jumpSkipping ---

    @Test
    fun `QM23 jumpSkipping w przod - wybrany na miejsce biezacego, przeskoczone zostaja w nadchodzacych`() {
        assertEquals(q(1, a, d, c, e), jumpSkipping(q(1, a, b, c, d, e), 3))
    }

    @Test
    fun `QM23 jumpSkipping z pierwszego i z dluzsza historia - index bez zmian`() {
        assertEquals(q(0, d, b, c), jumpSkipping(q(0, a, b, c, d), 3))
        assertEquals(q(2, a, b, e, d), jumpSkipping(q(2, a, b, c, d, e), 4))
        // Kilka przeskoczonych — zachowują kolejność za nowym bieżącym.
        assertEquals(q(1, a, e, c, d), jumpSkipping(q(1, a, b, c, d, e), 4))
    }

    @Test
    fun `QM23d jumpSkipping na sasiedni jak skipCurrent`() {
        val s = q(1, a, b, c, d)
        assertEquals(q(1, a, c, d), jumpSkipping(s, 2))
        assertEquals(skipCurrent(s), jumpSkipping(s, 2))
    }

    @Test
    fun `QM23a jumpSkipping wstecz jak jumpTo`() {
        val s = q(3, a, b, c, d)
        assertEquals(jumpTo(s, 1), jumpSkipping(s, 1))
        assertEquals(q(0, a, b, c, d), jumpSkipping(s, 0))
    }

    @Test
    fun `QM23b jumpSkipping bez biezacego jak jumpTo`() {
        val s = q(-1, a, b, c)
        assertEquals(q(0, a, b, c), jumpSkipping(s, 0))
        assertEquals(q(2, a, b, c), jumpSkipping(s, 2))
    }

    @Test
    fun `QM23c jumpSkipping na biezacy albo poza zakresem - ta sama referencja`() {
        val s = q(1, a, b, c)
        assertSame(s, jumpSkipping(s, 1))
        assertSame(s, jumpSkipping(s, 3))
        assertSame(s, jumpSkipping(s, -1))
        assertSame(EMPTY_QUEUE, jumpSkipping(EMPTY_QUEUE, 0))
    }

    @Test
    fun `QM22 QM23 nie mutuja argumentow`() {
        val ops: List<Pair<String, (QueueState) -> Any?>> = listOf(
            "skipCurrent" to { s -> skipCurrent(s) },
            "jumpSkipping" to { s -> jumpSkipping(s, 3) },
        )
        for ((name, op) in ops) {
            val s = QueueState(mutableListOf(a, b, c, d), 1)
            op(s)
            assertEquals(name, listOf(a, b, c, d), s.items)
            assertEquals(name, 1, s.index)
        }
    }

    // --- QM21 enqueueManual ---

    @Test
    fun `QM21 enqueueManual wstawia za blokiem recznie dodanych po biezacym`() {
        val m1 = qt("m1")
        val m2 = qt("m2")
        val m3 = qt("m3")
        val s = q(1, a, b, m1, m2, c, m3)
        val manual = setOf(m1.uid, m2.uid, m3.uid)
        assertEquals(q(1, a, b, m1, m2, x, c, m3), enqueueManual(s, x, manual))
    }

    @Test
    fun `QM21 enqueueManual bez bloku wstawia tuz za biezacym`() {
        assertEquals(q(0, a, x, b, c), enqueueManual(q(0, a, b, c), x, emptySet()))
        // Bieżący ręczny nie jest częścią bloku „po bieżącym”.
        assertEquals(q(0, a, x, b, c), enqueueManual(q(0, a, b, c), x, setOf(a.uid)))
    }

    @Test
    fun `QM21 enqueueManual kolejne dodane graja w kolejnosci dodania`() {
        val s1 = enqueueManual(q(0, a, b), x, emptySet())
        val s2 = enqueueManual(s1, y, setOf(x.uid))
        assertEquals(q(0, a, x, y, b), s2)
    }

    @Test
    fun `QM21 enqueueManual na pustej kolejce`() {
        assertEquals(q(-1, x), enqueueManual(EMPTY_QUEUE, x, emptySet()))
    }

    @Test
    fun `QM21 enqueueManual bez biezacego - blok od poczatku, index -1`() {
        val m1 = qt("m1")
        assertEquals(q(-1, m1, x, a, b), enqueueManual(q(-1, m1, a, b), x, setOf(m1.uid)))
        assertEquals(q(-1, x, a, b), enqueueManual(q(-1, a, b), x, emptySet()))
    }

    @Test
    fun `QM21 enqueueManual na ostatnim biezacym dopisuje na koniec`() {
        assertEquals(q(1, a, b, x), enqueueManual(q(1, a, b), x, emptySet()))
    }

    // --- brak mutacji argumentów ---

    @Test
    fun `QM funkcje nie mutuja argumentow`() {
        fun mutableState() = QueueState(mutableListOf(a, b, c, d), 1)
        val snapshot = listOf(a, b, c, d)
        val tracks = mutableListOf(x, y)
        val manual = mutableSetOf(c.uid, d.uid)

        val ops: List<Pair<String, (QueueState) -> Any?>> = listOf(
            "playNow" to { s -> playNow(s, x) },
            "enqueue" to { s -> enqueue(s, x) },
            "jumpTo" to { s -> jumpTo(s, 3) },
            "next" to { s -> next(s) },
            "prev" to { s -> prev(s) },
            "afterEnded" to { s -> afterEnded(s) },
            "removeAt" to { s -> removeAt(s, 1) },
            "removeAt przed" to { s -> removeAt(s, 0) },
            "moveItem" to { s -> moveItem(s, 0, 3) },
            "enqueueAll" to { s -> enqueueAll(s, tracks) },
            "clearManual" to { s -> clearManual(s, manual) },
            "enqueueManual" to { s -> enqueueManual(s, x, manual) },
        )
        for ((name, op) in ops) {
            val s = mutableState()
            op(s)
            assertEquals(name, snapshot, s.items)
            assertEquals(name, 1, s.index)
            assertEquals(name, listOf(x, y), tracks)
            assertEquals(name, setOf(c.uid, d.uid), manual)
        }

        val input = mutableListOf(a, b)
        playList(input, 1)
        assertEquals(listOf(a, b), input)
    }
}
