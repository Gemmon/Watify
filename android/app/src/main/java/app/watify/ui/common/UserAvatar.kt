package app.watify.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest

/**
 * What names a picture in the cache: its link without the signature, which changes on every read (T4).
 * A new picture is a new object, so its path is new too.
 */
internal fun avatarCacheKey(url: String): String = "avatar:" + url.substringBefore('?')

/**
 * The user's picture in a circle, or the initial of [name] until it loads. The link works for an hour;
 * a picture seen before comes from the cache after that. Decoration: the name stands beside it.
 */
@Composable
fun UserAvatar(name: String, url: String?, size: Dp, modifier: Modifier = Modifier) {
    val cacheKey = url?.let(::avatarCacheKey)
    var isLoaded by remember(cacheKey) { mutableStateOf(false) }
    Box(modifier.size(size)) {
        if (!isLoaded) InitialAvatar(name, size)
        if (cacheKey != null && !LocalInspectionMode.current) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(url)
                    .diskCacheKey(cacheKey)
                    .memoryCacheKey(cacheKey)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { isLoaded = true },
                modifier = Modifier.size(size).clip(CircleShape),
            )
        }
    }
}
