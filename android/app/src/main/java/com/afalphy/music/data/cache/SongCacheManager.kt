package com.afalphy.music.data.cache

import android.content.Context
import com.afalphy.music.data.api.NavidromeClient
import com.afalphy.music.data.network.NetworkStatus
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
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val cacheDir = File(context.cacheDir, "AudioCache").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "audio_cache_index.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val httpClient = OkHttpClient.Builder().build()
    private val downloadSemaphore = Semaphore(3) // Max 3 concurrent downloads
    private val activeJobs = ConcurrentHashMap<String, Job>()

    /** Song IDs whose in-flight download was triggered by playback rather than a user action. */
    private val autoDownloadIds = ConcurrentHashMap.newKeySet<String>()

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
    var maxSizeGB: Int = 5
        set(value) {
            field = value.coerceIn(1, 20)
            scope.launch { evictOldestIfNeeded() }
        }

    /**
     * When true, automatic (playback-triggered) cache downloads only run on unmetered
     * networks. Explicit user requests via [startDownload] bypass this gate.
     */
    var wifiOnlyDownloads: Boolean = false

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

    fun startDownload(song: Song) {
        enqueueDownload(song, isAuto = false)
    }

    /** Playback-triggered cache attempt. Skipped when the user skipped away from the track. */
    fun startAutoDownload(song: Song) {
        enqueueDownload(song, isAuto = true)
    }

    /**
     * Cancels an automatic download for [id] but never an explicit user request for the
     * same track. Used when the user skips past a song that was being auto-cached.
     */
    fun cancelAutoDownload(id: String) {
        if (!autoDownloadIds.contains(id)) return
        cancelDownload(id)
    }

    private fun enqueueDownload(song: Song, isAuto: Boolean) {
        if (!isEnabled || isSongCached(song.id) || activeJobs.containsKey(song.id)) return

        // Background caching is the thing users want gated on Wi-Fi; an explicit tap is not.
        if (isAuto && wifiOnlyDownloads && !NetworkStatus.isUnmetered(context)) return

        if (isAuto) {
            autoDownloadIds.add(song.id)
        } else {
            // An explicit request for the same track supersedes a pending auto-cache job.
            autoDownloadIds.remove(song.id)
        }

        val job = scope.launch {
            downloadSemaphore.withPermit {
                try {
                    _downloadingIds.value = _downloadingIds.value + song.id
                    _downloadProgress.value = _downloadProgress.value + (song.id to 0.05)

                    val downloadUrl = navidromeClient.getDownloadUrl(song.id)
                        ?: navidromeClient.getStreamUrl(song.id)
                        ?: return@withPermit

                    val request = Request.Builder().url(downloadUrl).build()
                    val ext = song.contentType?.substringAfterLast('/', "mp3") ?: "mp3"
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
                        _cachedSongIds.value = cachedTracks.keys.toSet()
                        _currentCacheSizeBytes.value += info.fileSize
                        saveIndex()
                        evictOldestIfNeeded()
                    }
                } catch (_: Exception) {
                    val temp = File(cacheDir, "${song.id}.tmp")
                    if (temp.exists()) temp.delete()
                } finally {
                    activeJobs.remove(song.id)
                    autoDownloadIds.remove(song.id)
                    _downloadingIds.value = _downloadingIds.value - song.id
                    _downloadProgress.value = _downloadProgress.value - song.id
                }
            }
        }
        activeJobs[song.id] = job
    }

    fun cancelDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        autoDownloadIds.remove(id)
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
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            _downloadingIds.value = emptySet()
            _downloadProgress.value = emptyMap()

            cacheDir.listFiles()?.forEach { it.delete() }
            cachedTracks.clear()
            _cachedSongIds.value = emptySet()
            _currentCacheSizeBytes.value = 0L
            indexFile.delete()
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
}
