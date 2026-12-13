package com.afalphy.music.data.cache

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.afalphy.music.data.api.NavidromeClient
import com.afalphy.music.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class CachedTrackInfo(
    val id: String,
    val title: String,
    val artist: String,
    val fileName: String,
    val fileSize: Long,
    var lastAccessed: Long
)

@OptIn(UnstableApi::class)
class SongCacheManager(
    private val context: Context,
    private val navidromeClient: NavidromeClient
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val cacheDir = File(context.cacheDir, "AudioCache").apply { mkdirs() }
    private val streamCacheDir = File(context.cacheDir, "ExoPlayerCache").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "audio_cache_index.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val httpClient = OkHttpClient.Builder().build()
    private val downloadSemaphore = Semaphore(3) // Max 3 concurrent manual downloads
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val cachedTracks = ConcurrentHashMap<String, CachedTrackInfo>()
    private val fullyCachedStreamKeys = ConcurrentHashMap.newKeySet<String>()

    private val _cachedSongIds = MutableStateFlow<Set<String>>(emptySet())
    val cachedSongIds: StateFlow<Set<String>> = _cachedSongIds.asStateFlow()

    private val _downloadingIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingIds: StateFlow<Set<String>> = _downloadingIds.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Map<String, Double>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Double>> = _downloadProgress.asStateFlow()

    private val _currentCacheSizeBytes = MutableStateFlow(0L)
    val currentCacheSizeBytes: StateFlow<Long> = _currentCacheSizeBytes.asStateFlow()

    @Volatile
    var isEnabled: Boolean = true

    @Volatile
    var maxSizeGB: Int = 5
        set(value) {
            field = value.coerceIn(1, 20)
            scope.launch { evictOldestIfNeeded() }
        }

    private val databaseProvider = StandaloneDatabaseProvider(context)
    private val dynamicLruEvictor = DynamicLruCacheEvictor {
        maxSizeGB.toLong() * 1024L * 1024L * 1024L
    }

    val streamCache: SimpleCache = SimpleCache(streamCacheDir, dynamicLruEvictor, databaseProvider).apply {
        addListenerForAllKeys()
    }

    private val streamCacheListener = object : Cache.Listener {
        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            updateStreamCacheStateForKey(span.key)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            updateStreamCacheStateForKey(span.key)
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
            // No size/completeness change
        }
    }

    init {
        loadIndex()
    }

    private fun SimpleCache.addListenerForAllKeys() {
        // Observe span additions/removals globally via key registration on demand and initial scan
        scope.launch {
            keys.forEach { key ->
                addListener(key, streamCacheListener)
                if (isStreamKeyFullyCached(key)) {
                    fullyCachedStreamKeys.add(key)
                }
            }
            refreshCacheMetrics()
        }
    }

    fun registerStreamCacheListener(songId: String) {
        try {
            streamCache.addListener(songId, streamCacheListener)
        } catch (_: Exception) {}
    }

    private fun isStreamKeyFullyCached(key: String): Boolean {
        return try {
            val contentLength = ContentMetadata.getContentLength(streamCache.getContentMetadata(key))
            contentLength != C.LENGTH_UNSET.toLong() &&
                contentLength > 0 &&
                streamCache.getCachedBytes(key, 0, contentLength) >= contentLength
        } catch (_: Exception) {
            false
        }
    }

    private fun updateStreamCacheStateForKey(key: String) {
        if (isStreamKeyFullyCached(key)) {
            fullyCachedStreamKeys.add(key)
        } else {
            fullyCachedStreamKeys.remove(key)
        }
        refreshCacheMetrics()
    }

    private fun refreshCacheMetrics() {
        val manualBytes = cachedTracks.values.sumOf { it.fileSize }
        val streamBytes = try {
            streamCache.cacheSpace
        } catch (_: Exception) {
            0L
        }
        _currentCacheSizeBytes.value = manualBytes + streamBytes
        _cachedSongIds.value = cachedTracks.keys + fullyCachedStreamKeys
    }

    private fun loadIndex() {
        scope.launch {
            if (indexFile.exists()) {
                try {
                    val content = indexFile.readText()
                    val list = json.decodeFromString<List<CachedTrackInfo>>(content)
                    cachedTracks.clear()
                    list.forEach {
                        val file = File(cacheDir, it.fileName)
                        if (file.exists()) {
                            cachedTracks[it.id] = it
                        }
                    }
                } catch (_: Exception) {}
            }
            refreshCacheMetrics()
        }
    }

    private fun saveIndex() {
        try {
            val list = cachedTracks.values.toList()
            val text = json.encodeToString(list)
            indexFile.writeText(text)
        } catch (_: Exception) {}
    }

    fun isSongCached(id: String): Boolean {
        if (!isEnabled) return false
        return cachedTracks.containsKey(id) || fullyCachedStreamKeys.contains(id) || isStreamKeyFullyCached(id)
    }

    fun getCachedFile(id: String): File? {
        if (!isEnabled) return null
        val info = cachedTracks[id] ?: return null
        val file = File(cacheDir, info.fileName)
        if (file.exists()) {
            info.lastAccessed = System.currentTimeMillis()
            scope.launch { saveIndex() }
            return file
        }
        return null
    }

    /**
     * Provides an ExoPlayer DataSource.Factory that streams while caching into SimpleCache
     * whenever caching is enabled, or bypasses SimpleCache when disabled.
     */
    fun createPlayerDataSourceFactory(): DataSource.Factory {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
        val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)

        val readWriteFactory = CacheDataSource.Factory()
            .setCache(streamCache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        return DataSource.Factory {
            if (isEnabled) {
                readWriteFactory.createDataSource()
            } else {
                upstreamFactory.createDataSource()
            }
        }
    }

    /**
     * Manual user-initiated download.
     */
    fun startDownload(song: Song) {
        if (!isEnabled || cachedTracks.containsKey(song.id) || activeJobs.containsKey(song.id)) return

        val job = scope.launch {
            downloadSemaphore.withPermit {
                try {
                    _downloadingIds.value = _downloadingIds.value + song.id
                    _downloadProgress.value = _downloadProgress.value + (song.id to 0.05)

                    val downloadUrl = navidromeClient.getDownloadUrl(song.id)
                        ?: navidromeClient.getStreamUrl(song.id)
                        ?: return@withPermit

                    val request = Request.Builder().url(downloadUrl).build()
                    val ext = normalizeExtension(song.contentType, song.suffix)
                    val tempFile = File(cacheDir, "${song.id}.tmp")
                    val targetFile = File(cacheDir, "${song.id}.$ext")

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IllegalStateException("Download failed")
                        val body = response.body ?: throw IllegalStateException("Empty body")
                        val totalBytes = body.contentLength()
                        var downloadedBytes = 0L

                        body.byteStream().use { input ->
                            FileOutputStream(tempFile).use { output ->
                                val buffer = ByteArray(8192)
                                var bytesRead: Int
                                while (input.read(buffer).also { bytesRead = it } != -1) {
                                    output.write(buffer, 0, bytesRead)
                                    downloadedBytes += bytesRead
                                    if (totalBytes > 0) {
                                        val progress = (downloadedBytes.toDouble() / totalBytes).coerceIn(0.05, 1.0)
                                        _downloadProgress.value = _downloadProgress.value + (song.id to progress)
                                    }
                                }
                            }
                        }
                    }

                    if (tempFile.exists()) {
                        if (targetFile.exists()) targetFile.delete()
                        tempFile.renameTo(targetFile)

                        val info = CachedTrackInfo(
                            id = song.id,
                            title = song.title,
                            artist = song.artist,
                            fileName = targetFile.name,
                            fileSize = targetFile.length(),
                            lastAccessed = System.currentTimeMillis()
                        )
                        cachedTracks[song.id] = info
                        saveIndex()
                        refreshCacheMetrics()
                        evictOldestIfNeeded()
                    }
                } catch (_: Exception) {
                    val temp = File(cacheDir, "${song.id}.tmp")
                    if (temp.exists()) temp.delete()
                } finally {
                    activeJobs.remove(song.id)
                    _downloadingIds.value = _downloadingIds.value - song.id
                    _downloadProgress.value = _downloadProgress.value - song.id
                }
            }
        }
        activeJobs[song.id] = job
    }

    private fun normalizeExtension(contentType: String?, suffix: String?): String {
        val raw = suffix?.lowercase()?.trim()
            ?: contentType?.substringAfterLast('/', "mp3")?.lowercase()?.trim()
            ?: "mp3"
        return when (raw) {
            "mpeg" -> "mp3"
            "x-flac" -> "flac"
            "x-m4a", "mp4" -> "m4a"
            "x-wav" -> "wav"
            "x-aiff" -> "aiff"
            else -> raw
        }
    }

    fun cancelDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        _downloadingIds.value = _downloadingIds.value - id
        _downloadProgress.value = _downloadProgress.value - id
        File(cacheDir, "$id.tmp").delete()
    }

    fun deleteSong(id: String) {
        val info = cachedTracks.remove(id)
        if (info != null) {
            File(cacheDir, info.fileName).delete()
            scope.launch { saveIndex() }
        }
        fullyCachedStreamKeys.remove(id)
        scope.launch {
            try {
                streamCache.removeResource(id)
            } catch (_: Exception) {}
            refreshCacheMetrics()
        }
        refreshCacheMetrics()
    }

    fun clearAll() {
        scope.launch {
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            _downloadingIds.value = emptySet()
            _downloadProgress.value = emptyMap()

            cacheDir.listFiles()?.forEach { it.delete() }
            cachedTracks.clear()
            indexFile.delete()

            fullyCachedStreamKeys.clear()
            try {
                streamCache.keys.toList().forEach { key ->
                    streamCache.removeResource(key)
                }
            } catch (_: Exception) {}

            refreshCacheMetrics()
        }
    }

    private suspend fun evictOldestIfNeeded() = withContext(Dispatchers.IO) {
        val maxBytes = maxSizeGB.toLong() * 1024L * 1024L * 1024L
        var streamBytes = try {
            streamCache.cacheSpace
        } catch (_: Exception) {
            0L
        }
        var manualBytes = cachedTracks.values.sumOf { it.fileSize }
        var totalBytes = manualBytes + streamBytes

        if (totalBytes <= maxBytes) return@withContext

        val sortedTracks = cachedTracks.values.sortedBy { it.lastAccessed }
        for (track in sortedTracks) {
            if (totalBytes <= maxBytes) break
            val file = File(cacheDir, track.fileName)
            if (file.exists()) {
                val size = file.length()
                if (file.delete()) {
                    cachedTracks.remove(track.id)
                    manualBytes -= size
                    totalBytes = manualBytes + streamBytes
                }
            } else {
                cachedTracks.remove(track.id)
            }
        }
        saveIndex()
        dynamicLruEvictor.evictToLimit(streamCache, maxOf(0L, maxBytes - manualBytes))
        refreshCacheMetrics()
    }
}

@UnstableApi
private class DynamicLruCacheEvictor(
    private val maxBytesProvider: () -> Long
) : CacheEvictor {

    private val leastRecentlyUsed = TreeSet<CacheSpan> { lhs, rhs ->
        val delta = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
        if (delta == 0L) lhs.compareTo(rhs) else if (delta < 0) -1 else 1
    }
    private var currentSize = 0L

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() {
        // Nothing to initialize
    }

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) {
            evictCache(cache, length)
        }
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.add(span)
        currentSize += span.length
        evictCache(cache, 0L)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.remove(span)
        currentSize -= span.length
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    fun evictToLimit(cache: Cache, targetMaxBytes: Long) {
        synchronized(this) {
            while (currentSize > targetMaxBytes && leastRecentlyUsed.isNotEmpty()) {
                try {
                    cache.removeSpan(leastRecentlyUsed.first())
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    private fun evictCache(cache: Cache, requiredSpace: Long) {
        val maxBytes = maxBytesProvider()
        while (currentSize + requiredSpace > maxBytes && leastRecentlyUsed.isNotEmpty()) {
            try {
                cache.removeSpan(leastRecentlyUsed.first())
            } catch (_: Exception) {
                break
            }
        }
    }
}
