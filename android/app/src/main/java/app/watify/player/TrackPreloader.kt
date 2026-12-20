package app.watify.player

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.data.tracks.PeaksRepository
import app.watify.data.tracks.StreamLink
import app.watify.data.tracks.Track
import app.watify.data.tracks.TracksRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Gets the tracks around the current one ready while it plays (P8), so that next, previous and opening
 * the player need not wait for the network. Every failure is silent: the track is then asked for when it
 * is needed, as without this class. Main thread only.
 */
class TrackPreloader(
    private val tracks: TracksRepository,
    private val peaks: PeaksRepository,
    private val clock: Clock,
    private val scope: CoroutineScope,
    /** Stores the beginning of the audio in the cache of the player. */
    private val audio: suspend (trackId: String, url: String) -> Unit,
    private val cover: (Track) -> Unit,
) {
    private val details = recent<Track>()
    private val links = recent<StreamLink>()
    private var prepared: List<String?> = emptyList()
    private var job: Job? = null

    /** What is known of a track, perhaps a little old: for showing at once, before it is read again. */
    fun known(trackId: String): Track? = details[trackId]

    /** A link that works for a while yet; null when one has to be asked for. */
    fun link(trackId: String): StreamLink? =
        links[trackId]?.takeIf { it.expiresAtMillis - clock.nowMillis() > LINK_MARGIN_MS }

    fun remember(trackId: String, link: StreamLink) {
        links[trackId] = link
    }

    /** The link did not work. */
    fun forgetLink(trackId: String) {
        links.remove(trackId)
    }

    /** Called often; does something only when one of the tracks is another one. */
    fun prepare(current: String, next: String?, previous: String?) {
        val wanted = listOf(current, next, previous)
        if (wanted == prepared) return
        prepared = wanted
        job?.cancel()
        job = scope.launch {
            launch { readDetails(current) }
            if (next != null) {
                launch { readDetails(next) }
                launch { readLink(next)?.let { audio(next, it.url) } }
            }
            if (previous != null) {
                // Its audio is in the cache since it played.
                launch { readDetails(previous) }
                launch { readLink(previous) }
            }
        }
    }

    /** Another user: what one may see, the other may not. */
    fun clear() {
        job?.cancel()
        prepared = emptyList()
        details.clear()
        links.clear()
    }

    private suspend fun readDetails(trackId: String) {
        if (trackId in details) return
        val track = ask { tracks.get(trackId) } ?: return
        details[trackId] = track
        cover(track)
        peaks.peaks(track)
    }

    private suspend fun readLink(trackId: String): StreamLink? {
        link(trackId)?.let { return it }
        val link = ask { tracks.streamLink(trackId) } ?: return null
        links[trackId] = link
        return link
    }

    /** Asks again after a failure, a few times: the network of a phone comes and goes. */
    private suspend fun <T> ask(request: suspend () -> ApiResult<T>): T? {
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_MS * attempt)
            when (val result = request()) {
                is ApiResult.Success -> return result.value
                // An answer from the server would be the same again.
                is ApiResult.Failure -> if (result.failure is ApiFailure.Http) return null
            }
        }
        return null
    }

    private fun <T> recent() = object : LinkedHashMap<String, T>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, T>) = size > REMEMBERED
    }

    private companion object {
        const val REMEMBERED = 20
        const val ATTEMPTS = 3
        const val RETRY_MS = 2_000L
        const val LINK_MARGIN_MS = 10 * 60_000L
    }
}
