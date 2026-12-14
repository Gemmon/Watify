package app.watify.player.queue

import app.watify.ui.testing.qt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PSP1–PSP8 w docs/mobile-spec.md (`serialize` / `parsePersisted` / `tracksToJson` / `tracksFromJson`). */
class PersistedTest {

    private val a = qt("a", durationSeconds = 12.5)
    private val b = qt("b", durationSeconds = null)
    private val c = qt("c", durationSeconds = 3.0)

    /** Poprawny element `items` w formacie z PSP (zgodnym z webem). */
    private fun item(
        uid: String,
        id: String = "r$uid",
        title: String = "Tytuł $uid",
        ownerId: String = "o$uid",
        ownerName: String = "Autor $uid",
        duration: String = "100.0",
    ) = """{"uid":"$uid","id":"$id","title":"$title","owner":{"id":"$ownerId","display_name":"$ownerName"},"duration_seconds":$duration}"""

    private fun track(uid: String, duration: Double? = 100.0) =
        QueueTrack(uid, "r$uid", "Tytuł $uid", "o$uid", "Autor $uid", duration)

    private fun doc(
        items: String = "[${item("1")},${item("2")}]",
        index: String = "1",
        rest: String = """"position":0,"volume":1""",
    ) = """{"queue":{"items":$items,"index":$index},$rest}"""

    private val defaults = Persisted()

    // --- PSP1 ---

    @Test
    fun `PSP1 round trip z source i manual`() {
        val p = Persisted(
            queue = QueueState(listOf(a, b, c), 1),
            positionMs = 42_000,
            volume = 0.5f,
            source = QueueSource.Playlist("pl-1"),
            manual = listOf(c.uid, a.uid),
        )
        assertEquals(p, parsePersisted(serialize(p)))
    }

    @Test
    fun `PSP1 round trip bez source i manual`() {
        val p = Persisted(queue = QueueState(listOf(a, b), -1), positionMs = 12_345)
        assertEquals(p, parsePersisted(serialize(p)))
    }

    @Test
    fun `PSP1 round trip domyslnego stanu`() {
        assertEquals(Persisted(), parsePersisted(serialize(Persisted())))
    }

    @Test
    fun `PSP1 serialize uzywa formatu webu, position w sekundach`() {
        val p = Persisted(
            queue = QueueState(listOf(a), 0),
            positionMs = 42_500,
            source = QueueSource.Playlist("pl-1"),
            manual = listOf(a.uid),
        )
        val o = Json.parseToJsonElement(serialize(p)).jsonObject
        val queue = o.getValue("queue").jsonObject
        assertEquals(0, queue.getValue("index").jsonPrimitive.int)
        val it0 = queue.getValue("items").jsonArray[0].jsonObject
        assertEquals("ua", it0.getValue("uid").jsonPrimitive.content)
        assertEquals("ra", it0.getValue("id").jsonPrimitive.content)
        assertEquals("Tytuł a", it0.getValue("title").jsonPrimitive.content)
        val owner = it0.getValue("owner").jsonObject
        assertEquals("oa", owner.getValue("id").jsonPrimitive.content)
        assertEquals("Autor a", owner.getValue("display_name").jsonPrimitive.content)
        assertEquals(12.5, it0.getValue("duration_seconds").jsonPrimitive.double, 1e-9)
        assertEquals(42.5, o.getValue("position").jsonPrimitive.double, 1e-9)
        assertEquals(1.0, o.getValue("volume").jsonPrimitive.double, 1e-9)
        val source = o.getValue("source").jsonObject
        assertEquals("playlist", source.getValue("kind").jsonPrimitive.content)
        assertEquals("pl-1", source.getValue("id").jsonPrimitive.content)
        assertEquals(JsonArray(listOf(JsonPrimitive("ua"))), o.getValue("manual"))
    }

    @Test
    fun `PSP1 serialize zapisuje duration_seconds zawsze, null i NaN jako null`() {
        val nan = qt("n", durationSeconds = Double.NaN)
        val p = Persisted(queue = QueueState(listOf(a, b, nan), 0))
        val items = Json.parseToJsonElement(serialize(p)).jsonObject
            .getValue("queue").jsonObject.getValue("items").jsonArray
        assertEquals(3, items.size)
        assertEquals(12.5, items[0].jsonObject.getValue("duration_seconds").jsonPrimitive.double, 1e-9)
        for (i in 1..2) {
            val o = items[i].jsonObject
            assertTrue("element $i: brak klucza duration_seconds: $o", "duration_seconds" in o)
            assertEquals("element $i", JsonNull, o.getValue("duration_seconds"))
        }
        assertNull(parsePersisted(serialize(p)).queue.items[2].durationSeconds)
    }

    @Test
    fun `PSP1 serialize pomija source przy null i manual przy pustej liscie`() {
        val o = Json.parseToJsonElement(
            serialize(Persisted(queue = QueueState(listOf(a), 0), positionMs = 1_000)),
        ).jsonObject
        assertFalse("nie oczekiwano klucza source: $o", "source" in o)
        assertFalse("nie oczekiwano klucza manual: $o", "manual" in o)
        assertTrue("queue" in o)
        assertTrue("position" in o)
        assertTrue("volume" in o)

        val withBoth = Json.parseToJsonElement(
            serialize(Persisted(queue = QueueState(listOf(a), 0), source = QueueSource.Playlist("p"), manual = listOf(a.uid))),
        ).jsonObject
        assertTrue("source" in withBoth)
        assertTrue("manual" in withBoth)
    }

    @Test
    fun `PSP1 serialize zapisuje index jako liczbe calkowita, -1 tez`() {
        val o = Json.parseToJsonElement(serialize(Persisted(queue = QueueState(listOf(a, b), -1)))).jsonObject
        assertEquals(-1, o.getValue("queue").jsonObject.getValue("index").jsonPrimitive.int)
    }

    @Test
    fun `PSP5 volume spoza zakresu po zapisie i odczycie przyciete`() {
        assertEquals(1f, parsePersisted(serialize(Persisted(volume = 2.5f))).volume)
        assertEquals(0f, parsePersisted(serialize(Persisted(volume = -0.5f))).volume)
    }

    @Test
    fun `PSP1 parsePersisted czyta zapis webu, position w sekundach`() {
        val raw = """{"queue":{"items":[${item("1", duration = "61.5")},${item("2", duration = "null")}],"index":1},""" +
            """"position":12.345,"volume":0.75,"source":{"kind":"playlist","id":"p7"},"manual":["2"]}"""
        val expected = Persisted(
            queue = QueueState(listOf(track("1", 61.5), track("2", null)), 1),
            positionMs = 12_345,
            volume = 0.75f,
            source = QueueSource.Playlist("p7"),
            manual = listOf("2"),
        )
        assertEquals(expected, parsePersisted(raw))
    }

    // --- PSP2 ---

    @Test
    fun `PSP2 brak danych, zly JSON, nie-obiekt, brak queue daja Persisted()`() {
        val raws = listOf(
            null, "", "   ", "{", "nie json", "null", "[]", "42", "\"tekst\"", "true",
            "{}", """{"position":10,"volume":0.5}""",
        )
        for (raw in raws) assertEquals("raw=$raw", defaults, parsePersisted(raw))
    }

    // --- PSP3 ---

    @Test
    fun `PSP3 queue nie-obiekt albo items nie-tablica - calosc domyslna`() {
        val rest = """"position":10,"volume":0.5,"source":{"kind":"playlist","id":"p"},"manual":["1"]"""
        val raws = listOf(
            """{"queue":5,$rest}""",
            """{"queue":"x",$rest}""",
            """{"queue":null,$rest}""",
            """{"queue":[],$rest}""",
            """{"queue":{"items":{},"index":0},$rest}""",
            """{"queue":{"items":"x","index":0},$rest}""",
            """{"queue":{"items":null,"index":0},$rest}""",
            """{"queue":{"index":0},$rest}""",
        )
        for (raw in raws) assertEquals("raw=$raw", defaults, parsePersisted(raw))
    }

    // --- PSP4 ---

    @Test
    fun `PSP4 niepoprawne elementy items odrzucane, index wskazuje ten sam utwor`() {
        val bad = listOf(
            """{"id":"r","title":"t","owner":{"id":"o","display_name":"O"}}""", // brak uid
            """{"uid":5,"id":"r","title":"t","owner":{"id":"o","display_name":"O"}}""", // uid nie-string
            """{"uid":"b1","title":"t","owner":{"id":"o","display_name":"O"}}""", // brak id
            """{"uid":"b2","id":7,"title":"t","owner":{"id":"o","display_name":"O"}}""", // id nie-string
            """{"uid":"b3","id":"r","owner":{"id":"o","display_name":"O"}}""", // brak title
            """{"uid":"b4","id":"r","title":null,"owner":{"id":"o","display_name":"O"}}""", // title null
            """{"uid":"b5","id":"r","title":"t"}""", // brak owner
            """{"uid":"b6","id":"r","title":"t","owner":"o"}""", // owner nie-obiekt
            """{"uid":"b7","id":"r","title":"t","owner":{"display_name":"O"}}""", // brak owner.id
            """{"uid":"b8","id":"r","title":"t","owner":{"id":1,"display_name":"O"}}""", // owner.id nie-string
            """{"uid":"b9","id":"r","title":"t","owner":{"id":"o"}}""", // brak owner.display_name
            """{"uid":"b10","id":"r","title":"t","owner":{"id":"o","display_name":false}}""", // display_name nie-string
            "5", "\"x\"", "null", "[]",
        )
        // Elementy: [1, złe..., 2, złe..., 3]; bieżący = 2.
        val items = listOf(item("1")) + bad + item("2") + bad + item("3")
        val index = 1 + bad.size
        val p = parsePersisted(doc(items = items.joinToString(",", "[", "]"), index = "$index"))
        assertEquals(QueueState(listOf(track("1"), track("2"), track("3")), 1), p.queue)
    }

    @Test
    fun `PSP4 bledny element bedacy biezacym daje index -1`() {
        val bad = """{"uid":"zly","id":"r","title":"t"}"""
        val p = parsePersisted(doc(items = "[${item("1")},$bad,${item("2")}]", index = "1"))
        assertEquals(QueueState(listOf(track("1"), track("2")), -1), p.queue)
    }

    @Test
    fun `PSP4 duration_seconds brak, null albo nie-liczba daje null, element zostaje`() {
        val noDuration = """{"uid":"1","id":"r1","title":"Tytuł 1","owner":{"id":"o1","display_name":"Autor 1"}}"""
        val items = "[$noDuration,${item("2", duration = "null")},${item("3", duration = "\"x\"")}," +
            "${item("4", duration = "7")},${item("5", duration = "2.25")}]"
        val p = parsePersisted(doc(items = items, index = "0"))
        assertEquals(
            listOf(track("1", null), track("2", null), track("3", null), track("4", 7.0), track("5", 2.25)),
            p.queue.items,
        )
        assertEquals(0, p.queue.index)
    }

    // --- PSP5 ---

    @Test
    fun `PSP5 index poza zakresem albo nie-liczba calkowita daje -1`() {
        for (index in listOf("2", "99", "-2", "1.5", "\"1\"", "null", "true")) {
            val p = parsePersisted(doc(index = index, rest = """"position":3,"volume":0.5"""))
            assertEquals("index=$index", QueueState(listOf(track("1"), track("2")), -1), p.queue)
            assertEquals("index=$index", 3_000L, p.positionMs)
            assertEquals("index=$index", 0.5f, p.volume)
        }
    }

    @Test
    fun `PSP5 index jako calkowita liczba zmiennoprzecinkowa 1_0 daje 1`() {
        val p = parsePersisted(doc(index = "1.0", rest = """"position":3,"volume":0.5"""))
        assertEquals(QueueState(listOf(track("1"), track("2")), 1), p.queue)
        assertEquals(0, parsePersisted(doc(index = "0.0")).queue.index)
    }

    @Test
    fun `PSP5 index ulamek, string albo spoza Int daje -1`() {
        // Rozstrzygnięcie po rundzie 1: ułamek, string i wartość spoza Int → -1.
        for (index in listOf("1.5", "0.5", "\"1\"", "\"0\"", "4294967297", "-4294967295", "1e300")) {
            val p = parsePersisted(doc(index = index, rest = """"position":3,"volume":0.5"""))
            assertEquals("index=$index", -1, p.queue.index)
            assertEquals("index=$index", listOf(track("1"), track("2")), p.queue.items)
            assertEquals("index=$index", 3_000L, p.positionMs)
        }
    }

    @Test
    fun `PSP5 brak index daje -1`() {
        val p = parsePersisted("""{"queue":{"items":[${item("1")}]},"position":1,"volume":1}""")
        assertEquals(QueueState(listOf(track("1")), -1), p.queue)
    }

    @Test
    fun `PSP5 position ujemne albo nie-liczba daje 0, reszta bez zmian`() {
        for (pos in listOf("-5", "-0.5", "\"10\"", "null", "{}", "true")) {
            val p = parsePersisted(doc(rest = """"position":$pos,"volume":0.5"""))
            assertEquals("position=$pos", 0L, p.positionMs)
            assertEquals("position=$pos", QueueState(listOf(track("1"), track("2")), 1), p.queue)
            assertEquals("position=$pos", 0.5f, p.volume)
        }
        assertEquals(0L, parsePersisted(doc(rest = """"volume":0.5""")).positionMs)
    }

    @Test
    fun `PSP5 position w sekundach zamieniane na ms z zaokragleniem`() {
        assertEquals(1_500L, parsePersisted(doc(rest = """"position":1.5,"volume":1""")).positionMs)
        assertEquals(42_000L, parsePersisted(doc(rest = """"position":42,"volume":1""")).positionMs)
        assertEquals(2L, parsePersisted(doc(rest = """"position":0.0016,"volume":1""")).positionMs)
    }

    @Test
    fun `PSP5 volume przycinane do 0-1, nie-liczba daje 1`() {
        // Rozstrzygnięcie po rundzie 1: volume przy odczycie przycinane do [0, 1] (PSP5); silnik zawsze zapisuje 1f.
        val cases = listOf("2" to 1f, "-1" to 0f, "0.25" to 0.25f, "0" to 0f, "\"x\"" to 1f, "null" to 1f)
        for ((v, expected) in cases) {
            val p = parsePersisted(doc(rest = """"position":3,"volume":$v"""))
            assertEquals("volume=$v", expected, p.volume)
            assertEquals("volume=$v", 3_000L, p.positionMs)
            assertEquals("volume=$v", 1, p.queue.index)
        }
        assertEquals(1f, parsePersisted(doc(rest = """"position":3""")).volume)
    }

    // --- PSP6 ---

    @Test
    fun `PSP6 poprawny source`() {
        val p = parsePersisted(doc(rest = """"position":0,"volume":1,"source":{"kind":"playlist","id":"p1"}"""))
        assertEquals(QueueSource.Playlist("p1"), p.source)
    }

    @Test
    fun `PSP6 zly source daje null i nie psuje reszty`() {
        val sources = listOf(
            """{"kind":"user","id":"p1"}""",
            """{"id":"p1"}""",
            """{"kind":"playlist"}""",
            """{"kind":"playlist","id":5}""",
            """{"kind":"playlist","id":null}""",
            "\"playlist\"",
            "5",
            "null",
            "[]",
        )
        for (src in sources) {
            val p = parsePersisted(doc(rest = """"position":3,"volume":0.5,"source":$src,"manual":["1"]"""))
            assertNull("source=$src", p.source)
            assertEquals("source=$src", QueueState(listOf(track("1"), track("2")), 1), p.queue)
            assertEquals("source=$src", 3_000L, p.positionMs)
            assertEquals("source=$src", 0.5f, p.volume)
            assertEquals("source=$src", listOf("1"), p.manual)
        }
        assertNull(parsePersisted(doc()).source)
    }

    // --- PSP7 ---

    @Test
    fun `PSP7 manual - tylko uid z kolejki, bez duplikatow, w kolejnosci zapisu`() {
        val items = "[${item("1")},${item("2")},${item("3")}]"
        val p = parsePersisted(
            doc(items = items, index = "0", rest = """"position":0,"volume":1,"manual":["3","nie-ma",5,"1","3",null,"2"]"""),
        )
        assertEquals(listOf("3", "1", "2"), p.manual)
    }

    @Test
    fun `PSP7 manual pomija uid odrzuconego elementu`() {
        val bad = """{"uid":"zly","id":"r","title":"t"}"""
        val p = parsePersisted(
            doc(items = "[${item("1")},$bad]", index = "0", rest = """"position":0,"volume":1,"manual":["zly","1"]"""),
        )
        assertEquals(listOf("1"), p.manual)
    }

    @Test
    fun `PSP7 manual nie-tablica albo brak daje pusta liste i nie psuje reszty`() {
        for (m in listOf("\"1\"", "5", "null", "{}")) {
            val p = parsePersisted(doc(rest = """"position":3,"volume":0.5,"manual":$m"""))
            assertEquals("manual=$m", emptyList<String>(), p.manual)
            assertEquals("manual=$m", QueueState(listOf(track("1"), track("2")), 1), p.queue)
            assertEquals("manual=$m", 3_000L, p.positionMs)
        }
        assertEquals(emptyList<String>(), parsePersisted(doc()).manual)
    }

    // --- PSP8 ---

    @Test
    fun `PSP8 tracksToJson i tracksFromJson round trip`() {
        val tracks = listOf(a, b, c, a.copy(uid = "drugi-a"))
        assertEquals(tracks, tracksFromJson(tracksToJson(tracks)))
        assertEquals(emptyList<QueueTrack>(), tracksFromJson(tracksToJson(emptyList())))
    }

    @Test
    fun `PSP8 tracksFromJson null i zly JSON daja pusta liste`() {
        for (raw in listOf(null, "", "{", "nie json", "null", "5", "{}")) {
            assertEquals("raw=$raw", emptyList<QueueTrack>(), tracksFromJson(raw))
        }
    }

    @Test
    fun `PSP8 tracksFromJson pomija zle elementy`() {
        // Rozstrzygnięcie po rundzie 1: tracksToJson = tablica JSON elementów w formacie `queue.items`.
        // Złe elementy doklejane do tablicy zwróconej przez tracksToJson.
        val json = tracksToJson(listOf(a, b))
        assertTrue("oczekiwano tablicy JSON: $json", Json.parseToJsonElement(json) is JsonArray)
        val inner = json.trim().removePrefix("[").removeSuffix("]")
        val raw = """[5,{"uid":"x"},$inner,null,{"uid":"y","id":"r","title":"t","owner":{"id":1,"display_name":"O"}}]"""
        assertEquals(listOf(a, b), tracksFromJson(raw))
        // Element w formacie zapisu (z webu) też jest czytany.
        assertEquals(listOf(track("1", 61.5)), tracksFromJson("[${item("1", duration = "61.5")}]"))
    }
}
