package com.afalphy.music

import com.afalphy.music.core.audio.PlayQueueManager
import com.afalphy.music.model.PlayMode
import com.afalphy.music.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayQueueManagerTest {

    private fun createSong(id: String, title: String) = Song(
        id = id,
        title = title,
        artist = "Artist",
        album = "Album"
    )

    @Test
    fun testQueueSettingAndNavigation() {
        val manager = PlayQueueManager()
        val s1 = createSong("1", "Song 1")
        val s2 = createSong("2", "Song 2")
        val s3 = createSong("3", "Song 3")

        manager.setQueue(listOf(s1, s2, s3), s2)
        assertEquals("2", manager.currentSong?.id)

        // Next
        val next = manager.nextSong()
        assertEquals("3", next?.id)

        // At end in SEQUENCE mode
        val atEnd = manager.nextSong()
        assertEquals(null, atEnd)

        // Previous
        val prev = manager.previousSong()
        assertEquals("2", prev?.id)
    }

    @Test
    fun testRepeatModes() {
        val manager = PlayQueueManager()
        val s1 = createSong("1", "Song 1")
        val s2 = createSong("2", "Song 2")
        manager.setQueue(listOf(s1, s2), s2)

        // Default is SEQUENCE
        assertEquals(PlayMode.SEQUENCE, manager.playMode.value)

        // Cycle to REPEAT_ALL
        manager.cycleRepeatMode()
        assertEquals(PlayMode.REPEAT_ALL, manager.playMode.value)

        // From last song in REPEAT_ALL -> wraps to first song
        val wrap = manager.nextSong()
        assertEquals("1", wrap?.id)

        // Cycle to REPEAT_ONE
        manager.cycleRepeatMode()
        assertEquals(PlayMode.REPEAT_ONE, manager.playMode.value)

        // Auto finish in REPEAT_ONE -> keeps same song
        val same = manager.nextSong(isAutoFinish = true)
        assertEquals("1", same?.id)

        // Cycle back to SEQUENCE
        manager.cycleRepeatMode()
        assertEquals(PlayMode.SEQUENCE, manager.playMode.value)
    }

    @Test
    fun testShuffleWithAnchor() {
        val manager = PlayQueueManager()
        val s1 = createSong("1", "Song 1")
        val s2 = createSong("2", "Song 2")
        val s3 = createSong("3", "Song 3")
        val s4 = createSong("4", "Song 4")
        manager.setQueue(listOf(s1, s2, s3, s4), s3)

        assertFalse(manager.isShuffleEnabled.value)
        assertEquals("3", manager.currentSong?.id)

        // Toggle shuffle
        manager.toggleShuffle()
        assertTrue(manager.isShuffleEnabled.value)
        // Current anchor song remains first
        assertEquals("3", manager.currentSong?.id)
        assertEquals(4, manager.currentQueue.value.size)

        // Toggle shuffle off restores original queue
        manager.toggleShuffle()
        assertFalse(manager.isShuffleEnabled.value)
        assertEquals("3", manager.currentSong?.id)
    }

    @Test
    fun testSortSongsByDateAdded() {
        val sOld = Song(id = "1", title = "Old Song", dateAdded = 1000L)
        val sMid = Song(id = "2", title = "Mid Song", dateAdded = 2000L)
        val sNew = Song(id = "3", title = "New Song", dateAdded = 3000L)
        val list = listOf(sMid, sOld, sNew)

        // Ascending (oldest first)
        val asc = list.sortedWith(compareBy { it.dateAdded ?: 0L })
        assertEquals(listOf("1", "2", "3"), asc.map { it.id })

        // Descending (newest first)
        val desc = list.sortedWith(compareByDescending { it.dateAdded ?: 0L })
        assertEquals(listOf("3", "2", "1"), desc.map { it.id })
    }
}
