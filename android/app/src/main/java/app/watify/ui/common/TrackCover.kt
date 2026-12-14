package app.watify.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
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

/**
 * A cover to load. [url] is the presigned link when the screen has one; without it the loader asks
 * the API, which happens for queue entries restored from disk.
 */
data class CoverRef(val trackId: String, val isLarge: Boolean, val url: String? = null) {
    /** Never the URL: that one differs every hour (T4). */
    val cacheKey: String get() = "cover:$trackId:${if (isLarge) 512 else 256}"
}

/** The links of one track's covers; both null when it has none. */
data class CoverLinks(val small: String?, val large: String?)

/** Finds a link for a [CoverRef] and gives the picture its stable cache key. */
class CoverInterceptor(
    private val diskCache: () -> DiskCache?,
    private val links: suspend (trackId: String) -> CoverLinks?,
) : Interceptor {
    /** Tracks known to have no cover, so the queue does not ask again and again. */
    private val without = ConcurrentHashMap.newKeySet<String>()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val ref = chain.request.data as? CoverRef ?: return chain.proceed()
        val url = ref.url
            // A stored picture is read by its key; the address only has to look like one.
            ?: "https://cover.invalid/${ref.trackId}".takeIf { isStored(ref) }
            ?: findLink(ref)
            ?: return ErrorResult(null, chain.request, NoCoverException())
        val request = chain.request.newBuilder()
            .data(url)
            .diskCacheKey(ref.cacheKey)
            .memoryCacheKey(ref.cacheKey)
            .build()
        return chain.withRequest(request).proceed()
    }

    private fun isStored(ref: CoverRef): Boolean =
        diskCache()?.openSnapshot(ref.cacheKey)?.use { true } ?: false

    private suspend fun findLink(ref: CoverRef): String? {
        if (ref.trackId in without) return null
        val found = links(ref.trackId) ?: return null
        val url = if (ref.isLarge) found.large ?: found.small else found.small ?: found.large
        if (url == null) without += ref.trackId
        return url
    }
}

class NoCoverException : Exception("The track has no cover")

/** The track's cover over the one generated from its id, which shows until (or unless) it loads. */
@Composable
fun TrackCover(trackId: String, url: String?, modifier: Modifier = Modifier, isLarge: Boolean = false) {
    Box(modifier, propagateMinConstraints = true) {
        Cover(trackId)
        if (url != null) Picture(CoverRef(trackId, isLarge, url))
    }
}

/** Like [TrackCover] for a queue entry, whose link is not known. */
@Composable
fun QueueCover(trackId: String, modifier: Modifier = Modifier) {
    Box(modifier, propagateMinConstraints = true) {
        Cover(trackId)
        Picture(CoverRef(trackId, isLarge = false))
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
