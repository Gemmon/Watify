package app.watify.player.queue

import androidx.compose.foundation.layout.size
import app.watify.data.playlists.Playlist
import kotlin.math.roundToLong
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

// The stored state of the player, as JSON.

data class Persisted(
    val queue: QueueState = EMPTY_QUEUE,
    val positionMs: Long = 0,
    /** Kept for the stored format; the app has no volume slider. */
    val volume: Float = 1f,
    val source: QueueSource? = null,
    val manual: List<String> = emptyList(),
)

private const val KIND_PLAYLIST = "playlist"

/** An element of `items`: `uid`, `id`, `title`, `owner{id, display_name}`, `duration_seconds`. */
private fun trackToJson(t: QueueTrack): JsonObject = buildJsonObject {
    put("uid", t.uid)
    put("id", t.id)
    put("title", t.title)
    putJsonObject("owner") {
        put("id", t.ownerId)
        put("display_name", t.ownerName)
    }
    // NaN and infinity are not JSON, so they are stored like an unknown length.
    put("duration_seconds", t.durationSeconds?.takeIf { it.isFinite() })
    put("listen_source", t.listenSource)
}

/** Writes only the known fields, `source` and `manual` only when there are any; `position` is in seconds. */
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

/** The JSON, or null when the text is not JSON. Never throws. */
private fun parseJson(raw: String?): JsonElement? {
    if (raw.isNullOrEmpty()) return null
    return try {
        Json.parseToJsonElement(raw)
    } catch (_: Exception) {
        null
    }
}

/** A JSON string (not a number, null or boolean), or null. */
private fun JsonElement?.stringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A finite JSON number (not a string, null or boolean), or null. */
private fun JsonElement?.numberOrNull(): Double? {
    val p = this as? JsonPrimitive ?: return null
    if (p.isString || p is JsonNull) return null
    return p.doubleOrNull?.takeIf { it.isFinite() }
}

/** A whole JSON number that fits an Int, also written as `1.0`, or null. */
private fun JsonElement?.intOrNull(): Int? {
    val d = numberOrNull() ?: return null
    if (d % 1.0 != 0.0 || d < Int.MIN_VALUE || d > Int.MAX_VALUE) return null
    return d.toInt()
}

/** A valid track or null. A missing or broken `duration_seconds` becomes null and the track stays. */
private fun parseTrack(v: JsonElement): QueueTrack? {
    val o = v as? JsonObject ?: return null
    val uid = o["uid"].stringOrNull() ?: return null
    val id = o["id"].stringOrNull() ?: return null
    val title = o["title"].stringOrNull() ?: return null
    val owner = o["owner"] as? JsonObject ?: return null
    val ownerId = owner["id"].stringOrNull() ?: return null
    val ownerName = owner["display_name"].stringOrNull() ?: return null
    return QueueTrack(
        uid, id, title, ownerId, ownerName,
        durationSeconds = o["duration_seconds"].numberOrNull(),
        listenSource = o["listen_source"].stringOrNull() ?: ListenSource.TRACK,
    )
}

/** A valid source of the queue or null. */
private fun parseSource(v: JsonElement?): QueueSource? {
    val o = v as? JsonObject ?: return null
    if (o["kind"].stringOrNull() != KIND_PLAYLIST) return null
    return QueueSource.Playlist(o["id"].stringOrNull() ?: return null)
}

/** Reads what was stored, whatever is in it. Never throws. */
fun parsePersisted(raw: String?): Persisted = try {
    parsePersistedUnsafe(raw)
} catch (_: Exception) {
    Persisted() // In case the data has a shape nobody thought of.
}

private fun parsePersistedUnsafe(raw: String?): Persisted {
    val data = parseJson(raw) as? JsonObject ?: return Persisted()
    val queue = data["queue"] as? JsonObject ?: return Persisted()
    val rawItems = queue["items"] as? JsonArray ?: return Persisted()
    val rawIndex = queue["index"].intOrNull()

    // Broken tracks are dropped. The index keeps pointing at the same track, or is -1 when that one is gone.
    val items = ArrayList<QueueTrack>(rawItems.size)
    var index = -1
    rawItems.forEachIndexed { k, v ->
        val track = parseTrack(v) ?: return@forEachIndexed
        if (k == rawIndex) index = items.size
        items += track
    }

    val position = data["position"].numberOrNull()?.takeIf { it >= 0 } ?: 0.0
    val volume = data["volume"].numberOrNull()?.coerceIn(0.0, 1.0)?.toFloat() ?: 1f

    // Only uids from the queue that was read, once each, in the stored order.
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

/** Tracks as JSON for the arguments of session commands, each written as in `items`. */
fun tracksToJson(tracks: List<QueueTrack>): String =
    buildJsonArray { tracks.forEach { add(trackToJson(it)) } }.toString()

/** Skips broken tracks; null, bad JSON or anything but an array gives an empty list. */
fun tracksFromJson(raw: String?): List<QueueTrack> = try {
    (parseJson(raw) as? JsonArray)?.mapNotNull(::parseTrack).orEmpty()
} catch (_: Exception) {
    emptyList()
}
