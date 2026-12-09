package com.afalphy.music.core.audio

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.afalphy.music.core.lyrics.LyricsParser
import com.afalphy.music.data.api.NavidromeClient
import com.afalphy.music.data.cache.SongCacheManager
import com.afalphy.music.data.db.AppDatabase
import com.afalphy.music.model.ParsedLyrics
import com.afalphy.music.model.PlayMode
import com.afalphy.music.model.PlaybackStatus
import com.afalphy.music.model.Song
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Listening time after which a streamed track is cached (or 25 % of the track, whichever is shorter). */
private const val PLAYBACK_CACHE_DELAY_MS = 15_000L

class AudioPlayerController(
    private val context: Context,
    private val navidromeClient: NavidromeClient,
    private val cacheManager: SongCacheManager,
    private val database: AppDatabase
) {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    val queueManager = PlayQueueManager()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private val _currentSong = MutableStateFlow<Song?>(null)
    val currentSong: StateFlow<Song?> = _currentSong.asStateFlow()

    private val _playbackStatus = MutableStateFlow(PlaybackStatus.STOPPED)
    val playbackStatus: StateFlow<PlaybackStatus> = _playbackStatus.asStateFlow()

    private val _currentPositionMs = MutableStateFlow(0L)
    val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _volume = MutableStateFlow(0.8f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _parsedLyrics = MutableStateFlow(ParsedLyrics())
    val parsedLyrics: StateFlow<ParsedLyrics> = _parsedLyrics.asStateFlow()

    private val _activeLyricIndex = MutableStateFlow(-1)
    val activeLyricIndex: StateFlow<Int> = _activeLyricIndex.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var tickerJob: Job? = null
    private var scrobbledCurrentSong = false
    private var playbackCacheTriggered = false

    init {
        initializeController()
    }

    private fun initializeController() {
        val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture?.addListener({
            try {
                mediaController = controllerFuture?.get()?.apply {
                    addListener(PlayerEventListener())
                    volume = _volume.value
                    syncRepeatMode(this)
                }
            } catch (e: Exception) {
                _errorMessage.value = "Failed to connect to playback service: ${e.message}"
            }
        }, MoreExecutors.directExecutor())
    }

    fun playSong(song: Song, inList: List<Song>) {
        queueManager.setQueue(inList, song)
        loadAndPlay(song)
    }

    private fun loadAndPlay(song: Song) {
        // Leaving the previous track: drop its auto-started download unless it is nearly done.
        _currentSong.value?.takeIf { it.id != song.id }?.let {
            cacheManager.cancelPlaybackDownloadIfUnfinished(it.id)
        }
        playbackCacheTriggered = false
        _currentSong.value = song
        _playbackStatus.value = PlaybackStatus.LOADING
        _currentPositionMs.value = 0L
        _durationMs.value = (song.duration * 1000).toLong()
        _parsedLyrics.value = ParsedLyrics()
        _activeLyricIndex.value = -1
        _errorMessage.value = null
        scrobbledCurrentSong = false

        scope.launch(Dispatchers.IO) {
            database.songDao().updateLastPlayed(song.id, System.currentTimeMillis())
        }

        // Fetch lyrics asynchronously
        scope.launch(Dispatchers.IO) {
            val lyricsContent = navidromeClient.getLyrics(song.id).getOrNull()
            val parsed = if (!lyricsContent.isNullOrBlank()) {
                LyricsParser.parse(lyricsContent, song.duration)
            } else {
                ParsedLyrics(lines = emptyList(), hasTimeTags = false)
            }
            withContext(Dispatchers.Main) {
                _parsedLyrics.value = parsed
            }
        }

        // Determine audio URI (cached local file or streaming URL)
        val cachedFile = cacheManager.getCachedFile(song.id)
        val audioUri: Uri = if (cachedFile != null) {
            Uri.fromFile(cachedFile)
        } else {
            val streamUrl = navidromeClient.getStreamUrl(song.id)
            if (streamUrl == null) {
                _playbackStatus.value = PlaybackStatus.ERROR
                _errorMessage.value = "Could not resolve stream URL"
                return
            }
            // Caching is deferred until the user has actually listened for a while (see maybeStartPlaybackCache).
            Uri.parse(streamUrl)
        }

        val coverArtUrl = navidromeClient.getCoverArtUrl(song.coverArt, 500)
        val mediaMetadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setArtworkUri(coverArtUrl?.let { Uri.parse(it) })
            .build()

        val mediaItem = MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(audioUri)
            .setMediaMetadata(mediaMetadata)
            .build()

        mediaController?.let { player ->
            player.setMediaItem(mediaItem)
            player.prepare()
            player.play()
        }

        startTicker()
    }

    fun togglePlayPause() {
        val player = mediaController ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            if (_currentSong.value != null) {
                player.play()
            } else {
                val next = queueManager.nextSong()
                if (next != null) loadAndPlay(next)
            }
        }
    }

    fun play() {
        mediaController?.play()
    }

    fun pause() {
        mediaController?.pause()
    }

    fun skipToNext() {
        val next = queueManager.nextSong(isAutoFinish = false)
        if (next != null) {
            loadAndPlay(next)
        }
    }

    fun skipToPrevious() {
        val curPos = _currentPositionMs.value
        // If track played > 3 seconds, previous restarts track
        if (curPos > 3000) {
            seekTo(0)
        } else {
            val prev = queueManager.previousSong()
            if (prev != null) {
                loadAndPlay(prev)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        _currentPositionMs.value = positionMs
        mediaController?.seekTo(positionMs)
        updateLyricIndex(positionMs)
        // A manual seek into the track means the user is really listening: start caching now.
        if (positionMs > 1000L) maybeStartPlaybackCache(positionMs, _durationMs.value, force = true)
    }

    fun setVolume(vol: Float) {
        val clamped = vol.coerceIn(0f, 1f)
        _volume.value = clamped
        mediaController?.volume = clamped
    }

    fun toggleShuffle() {
        queueManager.toggleShuffle()
    }

    fun cycleRepeatMode() {
        queueManager.cycleRepeatMode()
        syncRepeatMode()
    }

    private fun syncRepeatMode(player: Player? = mediaController) {
        if (player == null) return
        // Only REPEAT_ONE is delegated to ExoPlayer so it loops seamlessly in-place
        // without hitting STATE_ENDED; SEQUENCE and REPEAT_ALL advance via PlayQueueManager.
        player.repeatMode = when (queueManager.playMode.value) {
            PlayMode.REPEAT_ONE -> Player.REPEAT_MODE_ONE
            PlayMode.SEQUENCE, PlayMode.REPEAT_ALL -> Player.REPEAT_MODE_OFF
        }
    }

    fun playSongFromQueue(index: Int) {
        val song = queueManager.playSongAtIndex(index)
        if (song != null) {
            loadAndPlay(song)
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val player = mediaController
                if (player != null && player.isPlaying) {
                    val pos = player.currentPosition
                    val dur = player.duration
                    if (pos >= 0) _currentPositionMs.value = pos
                    if (dur > 0) _durationMs.value = dur

                    updateLyricIndex(pos)
                    val effectiveDur = if (dur > 0) dur else (_durationMs.value)
                    checkScrobble(pos, effectiveDur)
                    maybeStartPlaybackCache(pos, effectiveDur)
                }
                delay(250)
            }
        }
    }

    private fun updateLyricIndex(positionMs: Long) {
        val lyrics = _parsedLyrics.value
        if (!lyrics.hasTimeTags || lyrics.lines.isEmpty()) {
            _activeLyricIndex.value = -1
            return
        }

        val seconds = positionMs / 1000.0
        var found = -1
        for (i in lyrics.lines.indices) {
            val line = lyrics.lines[i]
            val end = line.end ?: Double.MAX_VALUE
            if (seconds >= line.start && seconds < end) {
                found = i
                break
            } else if (seconds >= line.start) {
                found = i
            }
        }
        _activeLyricIndex.value = found
    }

    /**
     * Starts caching the current (streamed) track once the user has listened for
     * min(15 s, 25 % of the track), or has seeked past that point.
     */
    private fun maybeStartPlaybackCache(posMs: Long, durMs: Long, force: Boolean = false) {
        if (playbackCacheTriggered) return
        val song = _currentSong.value ?: return
        if (!cacheManager.isEnabled) return
        if (cacheManager.isSongCached(song.id)) {
            playbackCacheTriggered = true
            return
        }
        val thresholdMs = if (durMs > 0) minOf(PLAYBACK_CACHE_DELAY_MS, durMs / 4) else PLAYBACK_CACHE_DELAY_MS
        if (!force && posMs < thresholdMs) return
        // Metered network: keep checking, so caching starts if the device joins Wi-Fi mid-track.
        if (cacheManager.isAutoCacheBlockedByNetwork()) return
        playbackCacheTriggered = true
        cacheManager.startPlaybackDownload(song)
    }

    private fun checkScrobble(posMs: Long, durMs: Long) {
        val song = _currentSong.value ?: return
        if (scrobbledCurrentSong) return

        // Subsonic scrobble specification: after playing for 4 minutes or half duration
        val playedEnough = (posMs >= 240_000) || (durMs > 0 && posMs >= durMs / 2)
        if (playedEnough) {
            scrobbledCurrentSong = true
            scope.launch(Dispatchers.IO) {
                navidromeClient.scrobble(song.id, submission = true)
                database.songDao().incrementPlayCountAndLastPlayed(song.id, System.currentTimeMillis())
            }
        }
    }

    private inner class PlayerEventListener : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    _playbackStatus.value = PlaybackStatus.LOADING
                }
                Player.STATE_READY -> {
                    _playbackStatus.value = if (mediaController?.isPlaying == true) {
                        PlaybackStatus.PLAYING
                    } else {
                        PlaybackStatus.PAUSED
                    }
                }
                Player.STATE_ENDED -> {
                    val next = queueManager.nextSong(isAutoFinish = true)
                    if (next != null) {
                        loadAndPlay(next)
                    } else {
                        _playbackStatus.value = PlaybackStatus.STOPPED
                    }
                }
                Player.STATE_IDLE -> {
                    _playbackStatus.value = PlaybackStatus.STOPPED
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                _playbackStatus.value = PlaybackStatus.PLAYING
            } else if (_playbackStatus.value == PlaybackStatus.PLAYING) {
                _playbackStatus.value = PlaybackStatus.PAUSED
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                _currentPositionMs.value = 0L
                _activeLyricIndex.value = -1
                scrobbledCurrentSong = false
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _playbackStatus.value = PlaybackStatus.ERROR
            _errorMessage.value = error.message ?: "Playback error"
        }
    }

    fun release() {
        tickerJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
    }
}
