package com.yohandeku.muse

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI

/**
 * Bounded HLS warm cache for Apple portrait artwork video bytes.
 *
 * Cache the selected playlist and first segment(s), then give the SAME cache
 * data source to Media3 when the song starts. Merely prefetching an m3u8 URL
 * would not make the first video frame available any faster.
 *
 * Never initialize SimpleCache from Compose/draw; do all disk and network IO
 * on Dispatchers.IO. This is HLS only; Spotify MP4 has its own cache.
 */
@OptIn(UnstableApi::class)
internal object AppleTallVideoCache {
    private const val MAX_CACHE_BYTES = 48L * 1024 * 1024
    private const val DIR_NAME = "apple-tall-hls-v1"
    private val openMutex = Mutex()
    @Volatile private var store: SimpleCache? = null

    suspend fun prepare(context: Context) {
        if (store != null) return
        withContext(Dispatchers.IO) {
            openMutex.withLock {
                if (store == null) {
                    store = runCatching {
                        SimpleCache(
                            File(context.applicationContext.cacheDir, DIR_NAME),
                            LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
                            StandaloneDatabaseProvider(context.applicationContext)
                        )
                    }.getOrNull()
                }
            }
        }
    }

    private fun sourceFactory(): CacheDataSource.Factory? {
        val cache = store ?: return null
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(
                DefaultHttpDataSource.Factory()
                    .setUserAgent("Muse/AppleTall")
                    .setConnectTimeoutMs(4_000)
                    .setReadTimeoutMs(8_000)
                    .setAllowCrossProtocolRedirects(false)
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun mediaSourceFactory(context: Context): DefaultMediaSourceFactory? {
        val factory = sourceFactory() ?: return null
        return DefaultMediaSourceFactory(context.applicationContext)
            .setDataSourceFactory(factory)
    }

}
