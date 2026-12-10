package com.afalphy.music.data.cache

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.LoadControl
import java.io.File

/**
 * Block-level cache that sits *inside* the player's data source, so the bytes ExoPlayer downloads to
 * play a track are written to disk as they stream in (one network stream for playback and caching).
 *
 * It only holds in-flight / partial tracks. As soon as a track is complete, [SongCacheManager] copies
 * it into the regular per-song audio cache (the one with index, eviction and offline playback) and the
 * entry is dropped from here. Leftovers are bounded by an LRU evictor.
 */
@OptIn(UnstableApi::class)
object StreamCache {
    private const val MAX_BYTES = 256L * 1024 * 1024

    @Volatile
    private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val appContext = context.applicationContext
            val dir = File(appContext.cacheDir, "StreamCache").apply { mkdirs() }
            return SimpleCache(
                dir,
                LeastRecentlyUsedCacheEvictor(MAX_BYTES),
                StandaloneDatabaseProvider(appContext)
            ).also { cache = it }
        }
    }

    /** Both player and background writer address a track by its Subsonic id, not by the salted URL. */
    private val keyFactory = CacheKeyFactory { dataSpec ->
        dataSpec.key ?: dataSpec.uri.getQueryParameter("id") ?: dataSpec.uri.toString()
    }

    private fun cacheDataSourceFactory(context: Context, flags: Int): CacheDataSource.Factory =
        CacheDataSource.Factory()
            .setCache(get(context))
            .setCacheKeyFactory(keyFactory)
            .setUpstreamDataSourceFactory(
                DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
            )
            .setFlags(flags)

    /**
     * Data source for ExoPlayer. Remote tracks go through the cache when [isCachingEnabled] says so
     * (evaluated whenever a new source is opened); `file://` etc. are handled by [DefaultDataSource].
     */
    fun playbackDataSourceFactory(context: Context, isCachingEnabled: () -> Boolean): DataSource.Factory {
        val appContext = context.applicationContext
        // No FLAG_BLOCK_ON_CACHE: playback must never wait for a background writer.
        val cached = cacheDataSourceFactory(appContext, CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val plain = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        val http = DataSource.Factory {
            if (isCachingEnabled()) cached.createDataSource() else plain.createDataSource()
        }
        return DefaultDataSource.Factory(appContext, http)
    }

    /** Data source for [androidx.media3.datasource.cache.CacheWriter] finishing a track in the background. */
    fun writerDataSource(context: Context): CacheDataSource =
        cacheDataSourceFactory(
            context,
            CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR or CacheDataSource.FLAG_BLOCK_ON_CACHE
        ).createDataSource()

    fun dataSpec(streamUrl: String, songId: String): DataSpec =
        DataSpec.Builder().setUri(Uri.parse(streamUrl)).setKey(songId).build()

    /** Total length of the track as reported by the server, or null if no request has resolved it yet. */
    fun contentLength(context: Context, songId: String): Long? {
        val length = ContentMetadata.getContentLength(get(context).getContentMetadata(songId))
        return length.takeIf { it != C.LENGTH_UNSET.toLong() && it > 0 }
    }

    /** 0.0..1.0 share of the track that is on disk, or null if the length is not known yet. */
    fun cachedFraction(context: Context, songId: String): Double? {
        val length = contentLength(context, songId) ?: return null
        val cached = get(context).getCachedBytes(songId, 0, length)
        return (cached.toDouble() / length).coerceIn(0.0, 1.0)
    }

    fun isFullyCached(context: Context, songId: String): Boolean {
        val length = contentLength(context, songId) ?: return false
        return get(context).isCached(songId, 0, length)
    }

    fun remove(context: Context, songId: String) {
        runCatching { get(context).removeResource(songId) }
    }

    fun clear(context: Context) {
        val c: Cache = get(context)
        runCatching { c.keys.toList().forEach { c.removeResource(it) } }
    }
}

/**
 * Lets ExoPlayer keep downloading a progressive track at full speed (up to [MAX_BUFFERED_BYTES] in RAM)
 * while [wantsFullBuffer] is true, instead of stopping ~50 s ahead of the playhead. Combined with
 * [StreamCache] this makes the single player connection fetch - and therefore cache - the whole track.
 * Everything else is delegated to the stock load control.
 */
@OptIn(UnstableApi::class)
class StreamCachingLoadControl(
    private val delegate: LoadControl,
    private val wantsFullBuffer: () -> Boolean
) : LoadControl by delegate {

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        // Always consult the delegate: it keeps internal hysteresis state.
        val stockDecision = delegate.shouldContinueLoading(parameters)
        if (stockDecision) return true
        return wantsFullBuffer() && delegate.allocator.totalBytesAllocated < MAX_BUFFERED_BYTES
    }

    private companion object {
        const val MAX_BUFFERED_BYTES = 96 * 1024 * 1024
    }
}
