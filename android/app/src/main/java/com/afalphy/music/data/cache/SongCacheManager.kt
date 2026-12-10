package com.afalphy.music.data.cache

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheWriter
import com.afalphy.music.data.api.NavidromeClient
import com.afalphy.music.model.Song
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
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

class SongCacheManager(
    private val context: Context,
    private val navidromeClient: NavidromeClient
) {
    // Uncaught exceptions in any of the jobs below are logged instead of crashing the process; caching
    // must never be able to take the app down.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            android.util.Log.e("SongCacheManager", "Cache job failed", e)
        }
    )
    private val cacheDir = File(context.cacheDir, "AudioCache").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "audio_cache_index.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val httpClient = OkHttpClient.Builder().build()
    private val downloadSemaphore = Semaphore(3) // Max 3 concurrent downloads
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val cachedTracks = ConcurrentHashMap<String, CachedTrackInfo>()

    private val _cachedSongIds = MutableStateFlow<Set<String>>(emptySet())
    val cachedSongIds: StateFlow<Set<String>> = _cachedSongIds.asStateFlow()

    private val _downloadingIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingIds: StateFlow<Set<String>> = _downloadingIds.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Map<String, Double>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Double>> = _downloadProgress.asStateFlow()

    private val _currentCacheSizeBytes = MutableStateFlow(0L)
    val currentCacheSizeBytes: StateFlow<Long> = _currentCacheSizeBytes.asStateFlow()

    var isEnabled: Boolean = true

    /** When true, playback-triggered automatic caching is skipped on metered (cellular / hotspot) networks. */
    @Volatile
    var wifiOnlyAutoCache: Boolean = true

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)

    /** Background writers that finish a partially streamed track after the player moved on. */
    private val activeWriters = ConcurrentHashMap<String, CacheWriter>()

    /** Tracks currently being copied from the stream cache into the audio cache. */
    private val promotingIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Id of the track ExoPlayer is currently streaming; set by the player controller. */
    @Volatile
    var playingStreamId: String? = null

    /** Tracks the user explicitly asked to cache ("Cache Track") that are being filled by the player's own stream. */
    private val manualStreamIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var meteredCheckedAtMs = 0L

    @Volatile
    private var meteredValue = false

    var maxSizeGB: Int = 5
        set(value) {
            field = value.coerceIn(1, 20)
            scope.launch { evictOldestIfNeeded() }
        }

    init {
        loadIndex()
    }

    private fun loadIndex() {
        scope.launch {
            if (indexFile.exists()) {
                try {
                    val content = indexFile.readText()
                    val list = json.decodeFromString<List<CachedTrackInfo>>(content)
                    cachedTracks.clear()
                    var totalSize = 0L
                    list.forEach {
                        val file = File(cacheDir, it.fileName)
                        if (file.exists()) {
                            cachedTracks[it.id] = it
                            totalSize += it.fileSize
                        }
                    }
                    _cachedSongIds.value = cachedTracks.keys.toSet()
                    _currentCacheSizeBytes.value = totalSize
                } catch (_: Exception) {}
            }
        }
    }

    private fun saveIndex() {
        try {
            val list = cachedTracks.values.toList()
            val text = json.encodeToString(list)
            indexFile.writeText(text)
        } catch (_: Exception) {}
    }

    fun isSongCached(id: String): Boolean = cachedTracks.containsKey(id)

    fun getCachedFile(id: String): File? {
        val info = cachedTracks[id] ?: return null
        val file = File(cacheDir, info.fileName)
        if (file.exists()) {
            info.lastAccessed = System.currentTimeMillis()
            scope.launch { saveIndex() }
            return file
        }
        return null
    }

    /** True when automatic (playback-triggered) caching must be deferred because of the current network. */
    fun isAutoCacheBlockedByNetwork(): Boolean {
        if (!wifiOnlyAutoCache) return false
        val now = SystemClock.elapsedRealtime()
        if (now - meteredCheckedAtMs > METERED_CACHE_MS) {
            meteredValue = runCatching { connectivityManager?.isActiveNetworkMetered == true }.getOrDefault(false)
            meteredCheckedAtMs = now
        }
        return meteredValue
    }

    // region Shared playback stream
    //
    // ExoPlayer reads remote tracks through StreamCache (a block cache inside its data source), so the
    // bytes it downloads to play are persisted as they arrive: one network stream for both purposes.
    // This manager (a) lets the player buffer the whole track when caching is wanted, (b) copies a
    // complete track into the regular audio cache, and (c) finishes half-streamed tracks in the
    // background once the player moves on.

    /** True while ExoPlayer should keep downloading beyond its normal look-ahead so the whole track gets cached. */
    fun wantsFullStreamBuffer(): Boolean {
        if (!isEnabled) return false
        // An explicit "Cache Track" on the playing song overrides the Wi-Fi-only rule.
        if (playingStreamId?.let { manualStreamIds.contains(it) } == true) return true
        return !isAutoCacheBlockedByNetwork()
    }

    /**
     * Call periodically while [song] is playing and when ExoPlayer stops loading. Reflects progress in
     * the UI and promotes the track into the audio cache as soon as every byte is on disk.
     */
    fun checkStreamedSong(song: Song) {
        if (!isEnabled || isSongCached(song.id) || promotingIds.contains(song.id)) return
        val fraction = StreamCache.cachedFraction(context, song.id) ?: return
        if (fraction >= 1.0) {
            promoteStreamedSong(song, removeStreamCopy = false)
        } else if (fraction > 0.0 && !activeJobs.containsKey(song.id)) {
            _downloadingIds.value = _downloadingIds.value + song.id
            _downloadProgress.value = _downloadProgress.value + (song.id to fraction.coerceAtLeast(0.05))
        }
    }

    /**
     * Call when playback leaves [song] (another track starts, the queue ends). A complete track is promoted;
     * one that is at least half streamed is finished in the background if the network allows; anything less
     * is left as a partial entry in the (LRU-bounded) stream cache, which also speeds up a quick replay.
     */
    fun onPlaybackLeft(song: Song) {
        val manual = manualStreamIds.remove(song.id)
        if (!isEnabled) {
            clearStreamUi(song.id)
            return
        }
        if (isSongCached(song.id)) {
            clearStreamUi(song.id)
            scope.launch { StreamCache.remove(context, song.id) }
            return
        }
        val fraction = StreamCache.cachedFraction(context, song.id)
        when {
            fraction == null && manual -> startLegacyDownload(song) // the stream never resolved a length
            fraction == null -> clearStreamUi(song.id)
            fraction >= 1.0 -> promoteStreamedSong(song, removeStreamCopy = true)
            // The user explicitly asked for this track: finish it whatever the network or progress.
            manual -> finishStreamedSongInBackground(song)
            fraction >= BACKGROUND_FINISH_FRACTION && !isAutoCacheBlockedByNetwork() -> finishStreamedSongInBackground(song)
            else -> clearStreamUi(song.id)
        }
    }

    /** The player is about to read [id] again; a background writer must not compete with it. */
    fun cancelStreamWriter(id: String) {
        activeWriters.remove(id)?.cancel()
    }

    private fun clearStreamUi(id: String) {
        if (activeJobs.containsKey(id) || promotingIds.contains(id)) return
        _downloadingIds.value = _downloadingIds.value - id
        _downloadProgress.value = _downloadProgress.value - id
    }

    private fun promoteStreamedSong(song: Song, removeStreamCopy: Boolean) {
        if (!promotingIds.add(song.id)) return
        scope.launch {
            try {
                _downloadingIds.value = _downloadingIds.value + song.id
                _downloadProgress.value = _downloadProgress.value + (song.id to 1.0)
                val ok = copyStreamCacheToFile(song)
                // The player may still be reading the stream copy of the current track; it is dropped
                // by onPlaybackLeft() instead.
                if (ok && removeStreamCopy) StreamCache.remove(context, song.id)
            } finally {
                promotingIds.remove(song.id)
                _downloadingIds.value = _downloadingIds.value - song.id
                _downloadProgress.value = _downloadProgress.value - song.id
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun finishStreamedSongInBackground(song: Song) {
        if (activeJobs.containsKey(song.id)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            downloadSemaphore.withPermit {
                try {
                    val streamUrl = navidromeClient.getStreamUrl(song.id) ?: return@withPermit
                    val writerDataSource = StreamCache.writerDataSource(context) ?: return@withPermit
                    val writer = CacheWriter(
                        writerDataSource,
                        StreamCache.dataSpec(streamUrl, song.id),
                        null
                    ) { requestLength, bytesCached, _ ->
                        if (requestLength > 0) {
                            val progress = (bytesCached.toDouble() / requestLength).coerceIn(0.05, 1.0)
                            _downloadProgress.value = _downloadProgress.value + (song.id to progress)
                        }
                    }
                    activeWriters[song.id] = writer
                    _downloadingIds.value = _downloadingIds.value + song.id
                    _downloadProgress.value = _downloadProgress.value + (song.id to 0.5)
                    writer.cache() // blocking; throws if cancelled or the network fails
                    if (copyStreamCacheToFile(song)) StreamCache.remove(context, song.id)
                } catch (_: Exception) {
                    // Keep whatever was fetched; it is reused if the track is played again.
                } finally {
                    activeWriters.remove(song.id)
                    activeJobs.remove(song.id)
                    _downloadingIds.value = _downloadingIds.value - song.id
                    _downloadProgress.value = _downloadProgress.value - song.id
                }
            }
        }
        activeJobs[song.id] = job
        job.start()
    }

    /** Concatenates the cached blocks of a fully streamed track into one file and registers it. */
    @OptIn(UnstableApi::class)
    private suspend fun copyStreamCacheToFile(song: Song): Boolean = withContext(Dispatchers.IO) {
        if (isSongCached(song.id)) return@withContext false
        val length = StreamCache.contentLength(context, song.id) ?: return@withContext false
        val streamCache = StreamCache.get(context) ?: return@withContext false
        if (!streamCache.isCached(song.id, 0, length)) return@withContext false

        val tempFile = File(cacheDir, "${song.id}.tmp")
        var written = 0L
        try {
            FileOutputStream(tempFile).use { output ->
                val buffer = ByteArray(64 * 1024)
                for (span in streamCache.getCachedSpans(song.id).sortedBy { it.position }) {
                    val file = span.file ?: continue
                    if (!span.isCached) continue
                    if (span.position + span.length <= written) continue
                    if (span.position > written) break // gap: not actually complete
                    // Only this span's own bytes: the file may hold just the span, or several spans.
                    var remaining = span.position + span.length - written
                    FileInputStream(file).use { input ->
                        var toSkip = written - span.position
                        while (toSkip > 0) {
                            val skipped = input.skip(toSkip)
                            if (skipped <= 0) break
                            toSkip -= skipped
                        }
                        while (true) {
                            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                            if (toRead <= 0) break
                            val read = input.read(buffer, 0, toRead)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            written += read
                            remaining -= read
                        }
                    }
                }
            }
        } catch (_: IOException) {
            tempFile.delete()
            return@withContext false
        }

        if (written != length) {
            tempFile.delete()
            return@withContext false
        }
        commitCachedFile(song, tempFile)
        true
    }

    // endregion

    /** Moves a finished download into the audio cache and registers it in the index. */
    private suspend fun commitCachedFile(song: Song, tempFile: File) {
        val ext = song.contentType?.substringAfterLast('/', "mp3") ?: "mp3"
        val targetFile = File(cacheDir, "${song.id}.$ext")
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
        _cachedSongIds.value = cachedTracks.keys.toSet()
        _currentCacheSizeBytes.value += info.fileSize
        saveIndex()
        evictOldestIfNeeded()
    }

    /**
     * Explicit "Cache Track". Reuses bytes that were already streamed instead of downloading the file a
     * second time: the track being played is completed by the player's own stream, a partially streamed
     * one is finished with a [CacheWriter]. Only tracks with nothing in the stream cache are downloaded
     * from scratch.
     */
    fun startDownload(song: Song) {
        if (!isEnabled || isSongCached(song.id) || activeJobs.containsKey(song.id) || promotingIds.contains(song.id)) return

        if (playingStreamId == song.id) {
            // ExoPlayer is reading this track right now; a second connection would only compete with it.
            manualStreamIds.add(song.id)
            _downloadingIds.value = _downloadingIds.value + song.id
            _downloadProgress.value = _downloadProgress.value + (song.id to
                (StreamCache.cachedFraction(context, song.id) ?: 0.05).coerceAtLeast(0.05))
            checkStreamedSong(song)
            return
        }

        val fraction = StreamCache.cachedFraction(context, song.id)
        if (fraction != null && fraction > 0.0) {
            if (fraction >= 1.0) promoteStreamedSong(song, removeStreamCopy = true)
            else finishStreamedSongInBackground(song)
            return
        }

        startLegacyDownload(song)
    }

    /** Standalone download of the original file, independent of playback. */
    private fun startLegacyDownload(song: Song) {
        if (!isEnabled || isSongCached(song.id) || activeJobs.containsKey(song.id)) return

        val job = scope.launch {
            downloadSemaphore.withPermit {
                try {
                    _downloadingIds.value = _downloadingIds.value + song.id
                    _downloadProgress.value = _downloadProgress.value + (song.id to 0.05)

                    val downloadUrl = navidromeClient.getDownloadUrl(song.id)
                        ?: navidromeClient.getStreamUrl(song.id)
                        ?: return@withPermit

                    val request = Request.Builder().url(downloadUrl).build()
                    val tempFile = File(cacheDir, "${song.id}.tmp")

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
                        commitCachedFile(song, tempFile)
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

    fun cancelDownload(id: String) {
        manualStreamIds.remove(id)
        activeWriters.remove(id)?.cancel()
        activeJobs.remove(id)?.cancel()
        _downloadingIds.value = _downloadingIds.value - id
        _downloadProgress.value = _downloadProgress.value - id
        File(cacheDir, "$id.tmp").delete()
    }

    fun deleteSong(id: String) {
        val info = cachedTracks.remove(id) ?: return
        File(cacheDir, info.fileName).delete()
        _cachedSongIds.value = cachedTracks.keys.toSet()
        _currentCacheSizeBytes.value = maxOf(0L, _currentCacheSizeBytes.value - info.fileSize)
        scope.launch { saveIndex() }
    }

    fun clearAll() {
        scope.launch {
            activeWriters.values.forEach { it.cancel() }
            activeWriters.clear()
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            _downloadingIds.value = emptySet()
            _downloadProgress.value = emptyMap()

            cacheDir.listFiles()?.forEach { it.delete() }
            cachedTracks.clear()
            _cachedSongIds.value = emptySet()
            _currentCacheSizeBytes.value = 0L
            indexFile.delete()
            StreamCache.clear(context)
        }
    }

    private suspend fun evictOldestIfNeeded() = withContext(Dispatchers.IO) {
        val maxBytes = maxSizeGB.toLong() * 1024 * 1024 * 1024
        var currentBytes = _currentCacheSizeBytes.value
        if (currentBytes <= maxBytes) return@withContext

        val sortedTracks = cachedTracks.values.sortedBy { it.lastAccessed }
        for (track in sortedTracks) {
            if (currentBytes <= maxBytes) break
            val file = File(cacheDir, track.fileName)
            if (file.exists()) {
                val size = file.length()
                if (file.delete()) {
                    cachedTracks.remove(track.id)
                    currentBytes -= size
                }
            }
        }
        _cachedSongIds.value = cachedTracks.keys.toSet()
        _currentCacheSizeBytes.value = currentBytes
        saveIndex()
    }

    private companion object {
        const val METERED_CACHE_MS = 2_000L
        const val BACKGROUND_FINISH_FRACTION = 0.5
    }
}
