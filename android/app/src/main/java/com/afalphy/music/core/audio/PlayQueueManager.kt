package com.afalphy.music.core.audio

import com.afalphy.music.model.PlayMode
import com.afalphy.music.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlayQueueManager {
    private var originalQueue: List<Song> = emptyList()

    private val _currentQueue = MutableStateFlow<List<Song>>(emptyList())
    val currentQueue: StateFlow<List<Song>> = _currentQueue.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _playMode = MutableStateFlow(PlayMode.SEQUENCE)
    val playMode: StateFlow<PlayMode> = _playMode.asStateFlow()

    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    val currentSong: Song?
        get() {
            val idx = _currentIndex.value
            val q = _currentQueue.value
            return if (idx in q.indices) q[idx] else null
        }

    fun setQueue(songs: List<Song>, initialSong: Song?) {
        originalQueue = songs
        val baseQueue = if (_isShuffleEnabled.value) {
            shuffledWithAnchor(songs, initialSong)
        } else {
            songs
        }
        _currentQueue.value = baseQueue
        val foundIdx = if (initialSong != null) baseQueue.indexOfFirst { it.id == initialSong.id } else 0
        _currentIndex.value = if (foundIdx >= 0) foundIdx else 0
    }

    private fun shuffledWithAnchor(list: List<Song>, anchor: Song?): List<Song> {
        if (list.isEmpty()) return emptyList()
        val mutable = list.toMutableList()
        mutable.shuffle()
        if (anchor != null) {
            val idx = mutable.indexOfFirst { it.id == anchor.id }
            if (idx > 0) {
                mutable.removeAt(idx)
                mutable.add(0, anchor)
            }
        }
        return mutable
    }

    fun toggleShuffle() {
        val newShuffle = !_isShuffleEnabled.value
        _isShuffleEnabled.value = newShuffle
        val cur = currentSong

        if (newShuffle) {
            _currentQueue.value = shuffledWithAnchor(originalQueue, cur)
            _currentIndex.value = 0
        } else {
            _currentQueue.value = originalQueue
            _currentIndex.value = cur?.let { s -> originalQueue.indexOfFirst { it.id == s.id } } ?: 0
        }
    }

    fun cycleRepeatMode() {
        _playMode.value = when (_playMode.value) {
            PlayMode.SEQUENCE -> PlayMode.REPEAT_ALL
            PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SEQUENCE
        }
    }

    fun nextSong(isAutoFinish: Boolean = false): Song? {
        val q = _currentQueue.value
        if (q.isEmpty()) return null

        val curIdx = _currentIndex.value
        if (isAutoFinish && _playMode.value == PlayMode.REPEAT_ONE) {
            return q.getOrNull(curIdx)
        }

        val nextIdx = curIdx + 1
        return if (nextIdx < q.size) {
            _currentIndex.value = nextIdx
            q[nextIdx]
        } else if (_playMode.value == PlayMode.REPEAT_ALL) {
            _currentIndex.value = 0
            q.firstOrNull()
        } else {
            null
        }
    }

    fun previousSong(): Song? {
        val q = _currentQueue.value
        if (q.isEmpty()) return null

        val curIdx = _currentIndex.value
        val prevIdx = curIdx - 1
        return if (prevIdx >= 0) {
            _currentIndex.value = prevIdx
            q[prevIdx]
        } else if (_playMode.value == PlayMode.REPEAT_ALL) {
            _currentIndex.value = q.lastIndex
            q.lastOrNull()
        } else {
            _currentIndex.value = 0
            q.firstOrNull()
        }
    }

    fun playSongAtIndex(index: Int): Song? {
        val q = _currentQueue.value
        if (index in q.indices) {
            _currentIndex.value = index
            return q[index]
        }
        return null
    }

    fun clear() {
        originalQueue = emptyList()
        _currentQueue.value = emptyList()
        _currentIndex.value = -1
    }

    fun insertNext(song: Song) {
        val mutable = _currentQueue.value.toMutableList()
        val curIdx = _currentIndex.value
        val existingIdx = mutable.indexOfFirst { it.id == song.id }
        if (existingIdx >= 0) {
            if (existingIdx == curIdx) return
            mutable.removeAt(existingIdx)
            if (existingIdx < curIdx) {
                val targetIdx = curIdx.coerceIn(0, mutable.size)
                mutable.add(targetIdx, song)
                _currentIndex.value = curIdx - 1
            } else {
                val targetIdx = (curIdx + 1).coerceIn(0, mutable.size)
                mutable.add(targetIdx, song)
            }
        } else {
            if (mutable.isEmpty()) {
                mutable.add(song)
                _currentIndex.value = 0
            } else {
                val targetIdx = (curIdx + 1).coerceIn(0, mutable.size)
                mutable.add(targetIdx, song)
            }
        }
        _currentQueue.value = mutable
        if (!originalQueue.any { it.id == song.id }) {
            originalQueue = originalQueue + song
        }
    }

    fun append(song: Song) {
        val mutable = _currentQueue.value.toMutableList()
        val curIdx = _currentIndex.value
        val existingIdx = mutable.indexOfFirst { it.id == song.id }
        if (existingIdx >= 0) {
            if (existingIdx == curIdx) return
            mutable.removeAt(existingIdx)
            if (existingIdx < curIdx) {
                _currentIndex.value = curIdx - 1
            }
            mutable.add(song)
        } else {
            mutable.add(song)
            if (mutable.size == 1) {
                _currentIndex.value = 0
            }
        }
        _currentQueue.value = mutable
        if (!originalQueue.any { it.id == song.id }) {
            originalQueue = originalQueue + song
        }
    }
}
