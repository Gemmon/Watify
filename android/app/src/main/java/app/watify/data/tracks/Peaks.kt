package app.watify.data.tracks

import androidx.compose.foundation.layout.size
import java.io.IOException
import java.util.Collections
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** The loudness of a track over its length, for drawing the waveform. */
fun interface PeaksRepository {
    /** Values from 0 to 1, or null when there are none to draw. Never fails. */
    suspend fun peaks(track: Track): List<Float>?
}

/** Reads `peaks_url` with the storage client and remembers the last few tracks by id. */
class DefaultPeaksRepository(private val storageClient: OkHttpClient) : PeaksRepository {
    private val known = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<Float>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, List<Float>>) = size > REMEMBERED
        },
    )

    override suspend fun peaks(track: Track): List<Float>? {
        known[track.id]?.let { return it }
        val url = track.peaksUrl ?: return null
        val body = try {
            runInterruptible(Dispatchers.IO) {
                storageClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.isSuccessful) response.body.string() else null
                }
            }
        } catch (_: IOException) {
            null
        }
        return body?.let(::parsePeaks)?.also { known[track.id] = it }
    }

    private companion object {
        const val REMEMBERED = 20
    }
}

/** Anything but a list of numbers draws nothing. */
internal fun parsePeaks(json: String): List<Float>? {
    val array = try {
        Json.parseToJsonElement(json) as? JsonArray
    } catch (_: IllegalArgumentException) {
        null
    }
    if (array.isNullOrEmpty()) return null
    return array.map { value ->
        val number = (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        if (number == null || !number.isFinite()) return null
        number.toFloat().coerceIn(0f, 1f)
    }
}

/** One value per bar: the loudest peak in its slice, never quite zero. */
internal fun barHeights(peaks: List<Float>, bars: Int): List<Float> = List(bars.coerceAtLeast(0)) { bar ->
    val from = bar * peaks.size / bars
    val to = max(from + 1, (bar + 1) * peaks.size / bars)
    peaks.subList(from, to).max().coerceAtLeast(0.04f)
}
