package com.afalphy.music

import com.afalphy.music.model.Song
import com.afalphy.music.model.SongSortOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongSortOptionTest {

    @Test
    fun testLastPlayedSortDescendingPlacesRecentFirstAndUnplayedLast() {
        val songs = listOf(
            Song(id = "1", title = "Never Played", lastPlayed = null),
            Song(id = "2", title = "Older", lastPlayed = 1_000L),
            Song(id = "3", title = "Newest", lastPlayed = 3_000L),
            Song(id = "4", title = "Middle", lastPlayed = 2_000L)
        )

        val sortedDesc = SongSortOption.LAST_PLAYED.sortSongs(songs, ascending = false)
        assertEquals(listOf("3", "4", "2", "1"), sortedDesc.map { it.id })

        val sortedAsc = SongSortOption.LAST_PLAYED.sortSongs(songs, ascending = true)
        assertEquals(listOf("1", "2", "4", "3"), sortedAsc.map { it.id })
    }

    @Test
    fun testDefaultDirectionWhenSwitchingSortOptions() {
        assertFalse(
            SongSortOption.LAST_PLAYED.nextAscendingAfterSwitchingFrom(
                previous = SongSortOption.TITLE,
                previousAscending = true
            )
        )
        assertTrue(
            SongSortOption.TITLE.nextAscendingAfterSwitchingFrom(
                previous = SongSortOption.LAST_PLAYED,
                previousAscending = false
            )
        )
    }
}
