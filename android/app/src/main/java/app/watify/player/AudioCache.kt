package app.watify.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient

/** Played audio on disk (P4). One per process: `SimpleCache` locks its folder. */
@OptIn(UnstableApi::class)
class AudioCache(context: Context, storageClient: OkHttpClient) {
    private val cache = SimpleCache(
        File(context.cacheDir, "audio"),
        LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        StandaloneDatabaseProvider(context),
    )

    val dataSourceFactory: DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(storageClient))
        // A full or broken disk must not stop the music.
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /**
     * Stores the beginning of a track (P8). It opens the whole file and stops reading early, so the cache
     * also learns the length, which the player needs for the duration and for seeking.
     */
    suspend fun preload(trackId: String, url: String) = runInterruptible(Dispatchers.IO) {
        val source = dataSourceFactory.createDataSource()
        try {
            source.open(DataSpec.Builder().setUri(Uri.parse(url)).setKey(trackId).build())
            val buffer = ByteArray(16 * 1024)
            var left = PRELOAD_BYTES
            while (left > 0) {
                val read = source.read(buffer, 0, minOf(buffer.size, left))
                if (read == C.RESULT_END_OF_INPUT) break
                left -= read
            }
        } catch (_: IOException) {
            // The player asks again when it needs the track.
        } finally {
            try {
                source.close()
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        /** About half a minute of a stream. */
        const val PRELOAD_BYTES = 512 * 1024
        const val MAX_BYTES = 256L * 1024 * 1024
    }
}
