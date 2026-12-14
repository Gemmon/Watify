package app.watify.player.queue

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToLong

// Zapis stanu odtwarzacza — PSP w docs/mobile-spec.md (format JSON zgodny z webem).

data class Persisted(
    val queue: QueueState = EMPTY_QUEUE,
    val positionMs: Long = 0,
    /** Zgodność z webem; mobile nie ma suwaka głośności. */
    val volume: Float = 1f,
    val source: QueueSource? = null,
    val manual: List<String> = emptyList(),
)

private const val KIND_PLAYLIST = "playlist"

/** Element `items` w formacie webu: `uid`, `id`, `title`, `owner{id, display_name}`, `duration_seconds`. */
private fun trackToJson(t: QueueTrack): JsonObject = buildJsonObject {
    put("uid", t.uid)
    put("id", t.id)
    put("title", t.title)
    putJsonObject("owner") {
        put("id", t.ownerId)
        put("display_name", t.ownerName)
    }
    // NaN / nieskończoność nie są poprawnym JSON-em — zapisujemy jak brak długości.
    put("duration_seconds", t.durationSeconds?.takeIf { it.isFinite() })
}

/** PSP — zapisuje wyłącznie pola z kontraktu; `source` i `manual` tylko, gdy są. `position` w sekundach. */
fun serialize(p: Persisted): String = buildJsonObject {
    putJsonObject("queue") {
        put("items", JsonArray(p.queue.items.map(::trackToJson)))
        put("index", p.queue.index)
    }
    put("position", p.positionMs / 1000.0)
    put("volume", if (p.volume.isNaN()) 1f else p.volume.coerceIn(0f, 1f))
    when (val s = p.source) {
        is QueueSource.Playlist -> putJsonObject("source") {
            put("kind", KIND_PLAYLIST)
            put("id", s.id)
        }
        null -> Unit
    }
    if (p.manual.isNotEmpty()) putJsonArray("manual") { p.manual.forEach { add(JsonPrimitive(it)) } }
}.toString()

/** JSON albo null, gdy tekst nie jest poprawnym JSON-em (nigdy nie rzuca). */
private fun parseJson(raw: String?): JsonElement? {
    if (raw.isNullOrEmpty()) return null
    return try {
        Json.parseToJsonElement(raw)
    } catch (_: Exception) {
        null
    }
}

/** String JSON-a (nie liczba, nie null, nie boolean) albo null. */
private fun JsonElement?.stringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Skończona liczba JSON-a (nie string, nie null, nie boolean) albo null. */
private fun JsonElement?.numberOrNull(): Double? {
    val p = this as? JsonPrimitive ?: return null
    if (p.isString || p is JsonNull) return null
    return p.doubleOrNull?.takeIf { it.isFinite() }
}

/** Liczba całkowita JSON-a mieszcząca się w Int (także zapis `1.0`, jak w JS) albo null. */
private fun JsonElement?.intOrNull(): Int? {
    val d = numberOrNull() ?: return null
    if (d % 1.0 != 0.0 || d < Int.MIN_VALUE || d > Int.MAX_VALUE) return null
    return d.toInt()
}

/** Poprawny utwór albo null. `duration_seconds` brak / null / nie-liczba → null (utwór zostaje). */
private fun parseTrack(v: JsonElement): QueueTrack? {
    val o = v as? JsonObject ?: return null
    val uid = o["uid"].stringOrNull() ?: return null
    val id = o["id"].stringOrNull() ?: return null
    val title = o["title"].stringOrNull() ?: return null
    val owner = o["owner"] as? JsonObject ?: return null
    val ownerId = owner["id"].stringOrNull() ?: return null
    val ownerName = owner["display_name"].stringOrNull() ?: return null
    return QueueTrack(uid, id, title, ownerId, ownerName, o["duration_seconds"].numberOrNull())
}

/** PSP6 — poprawne źródło kolejki albo null. */
private fun parseSource(v: JsonElement?): QueueSource? {
    val o = v as? JsonObject ?: return null
    if (o["kind"].stringOrNull() != KIND_PLAYLIST) return null
    return QueueSource.Playlist(o["id"].stringOrNull() ?: return null)
}

/** PSP1–PSP7 — w pełni defensywny odczyt zapisu; nigdy nie rzuca. */
fun parsePersisted(raw: String?): Persisted = try {
    parsePersistedUnsafe(raw)
} catch (_: Exception) {
    Persisted() // Zabezpieczenie na wypadek nieprzewidzianego kształtu danych.
}

private fun parsePersistedUnsafe(raw: String?): Persisted {
    val data = parseJson(raw) as? JsonObject ?: return Persisted()
    val queue = data["queue"] as? JsonObject ?: return Persisted()
    val rawItems = queue["items"] as? JsonArray ?: return Persisted()
    val rawIndex = queue["index"].intOrNull()

    // Odrzucamy złe elementy; index ma wskazywać ten sam utwór, a gdy ten odpadł (lub był poza zakresem) — -1.
    val items = ArrayList<QueueTrack>(rawItems.size)
    var index = -1
    rawItems.forEachIndexed { k, v ->
        val track = parseTrack(v) ?: return@forEachIndexed
        if (k == rawIndex) index = items.size
        items += track
    }

    val position = data["position"].numberOrNull()?.takeIf { it >= 0 } ?: 0.0
    val volume = data["volume"].numberOrNull()?.coerceIn(0.0, 1.0)?.toFloat() ?: 1f

    // PSP7 — tylko uid z odczytanej kolejki, bez duplikatów, w kolejności zapisu.
    val uids = items.mapTo(HashSet()) { it.uid }
    val manual = (data["manual"] as? JsonArray)
        ?.mapNotNull { it.stringOrNull()?.takeIf { u -> u in uids } }
        ?.distinct()
        .orEmpty()

    return Persisted(
        queue = if (items.isEmpty()) EMPTY_QUEUE else QueueState(items.toList(), index),
        positionMs = (position * 1000).roundToLong(),
        volume = volume,
        source = parseSource(data["source"]),
        manual = manual,
    )
}

/** PSP8 — lista utworów jako JSON (argumenty komend sesji); format elementu jak w `items`. */
fun tracksToJson(tracks: List<QueueTrack>): String =
    buildJsonArray { tracks.forEach { add(trackToJson(it)) } }.toString()

/** PSP8 — niepoprawne elementy pomijane; null / zły JSON / nie-tablica → pusta lista. */
fun tracksFromJson(raw: String?): List<QueueTrack> = try {
    (parseJson(raw) as? JsonArray)?.mapNotNull(::parseTrack).orEmpty()
} catch (_: Exception) {
    emptyList()
}
