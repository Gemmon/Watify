package app.watify.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A cover to load. [url] is the presigned link when the screen has one; without it the loader asks
 * the API, which happens for queue entries restored from disk. [version] is the API's cover version.
 */
data class CoverRef(
    val trackId: String,
    val isLarge: Boolean,
    val url: String? = null,
    val version: String? = null,
) {
    /**
     * Never the URL: that one differs every hour (T4). The version, because a changed cover keeps
     * its object keys (#122): without it the old picture would stay on every device.
     */
    val cacheKey: String get() = "cover:$trackId:${version ?: "-"}:${if (isLarge) 512 else 256}"
}

/** The links of one track's covers and their version; all null when it has none. */
data class CoverLinks(val small: String?, val large: String?, val version: String? = null)

/**
 * The cover version last seen for each track, so a queue entry, which has no link of its own,
 * shows a new cover as soon as any screen has seen it (#122).
 */
object CoverVersions {
    private val known = MutableStateFlow<Map<String, String>>(emptyMap())
    val all: StateFlow<Map<String, String>> = known.asStateFlow()

    fun note(trackId: String, version: String?) {
        if (version != null && known.value[trackId] != version) known.update { it + (trackId to version) }
    }
}

/** Finds a link for a [CoverRef] and gives the picture its stable cache key. */
class CoverInterceptor(
    private val diskCache: () -> DiskCache?,
    private val links: suspend (trackId: String) -> CoverLinks?,
) : Interceptor {
    /** Tracks known to have no cover, so the queue does not ask again and again. */
    private val without = ConcurrentHashMap.newKeySet<String>()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val asked = chain.request.data as? CoverRef ?: return chain.proceed()
        val ref = when {
            asked.url != null -> asked
            // A stored picture is read by its key; the address only has to look like one.
            asked.version != null && isStored(asked) -> asked.copy(url = "https://cover.invalid/${asked.trackId}")
            else -> findLink(asked)
        } ?: return ErrorResult(null, chain.request, NoCoverException())
        CoverVersions.note(ref.trackId, ref.version)
        val request = chain.request.newBuilder()
            .data(ref.url!!)
            .diskCacheKey(ref.cacheKey)
            .memoryCacheKey(ref.cacheKey)
            .build()
        return chain.withRequest(request).proceed()
    }

    private fun isStored(ref: CoverRef): Boolean =
        diskCache()?.openSnapshot(ref.cacheKey)?.use { true } ?: false

    private suspend fun findLink(ref: CoverRef): CoverRef? {
        if (ref.trackId in without) return null
        val found = links(ref.trackId) ?: return null
        val url = if (ref.isLarge) found.large ?: found.small else found.small ?: found.large
        if (url == null) without += ref.trackId
        return url?.let { ref.copy(url = it, version = found.version) }
    }
}

class NoCoverException : Exception("The track has no cover")

/** The track's cover over the one generated from its id, which shows until (or unless) it loads. */
@Composable
fun TrackCover(
    trackId: String,
    url: String?,
    modifier: Modifier = Modifier,
    isLarge: Boolean = false,
    version: String? = null,
) {
    Box(modifier, propagateMinConstraints = true) {
        Cover(trackId)
        if (url != null) Picture(CoverRef(trackId, isLarge, url, version))
    }
}

/** Like [TrackCover] for a queue entry, whose link is not known. */
@Composable
fun QueueCover(trackId: String, modifier: Modifier = Modifier) {
    val versions by CoverVersions.all.collectAsState()
    Box(modifier, propagateMinConstraints = true) {
        Cover(trackId)
        Picture(CoverRef(trackId, isLarge = false, version = versions[trackId]))
    }
}

@Composable
private fun Picture(ref: CoverRef) {
    if (LocalInspectionMode.current) return
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(ref).build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
    )
}
