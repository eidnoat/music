package com.afalphy.music.model

enum class SongSortOption(val title: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    ALBUM("Album"),
    DATE_ADDED("Date Added"),
    DURATION("Duration"),
    PLAY_COUNT("Play Count"),
    LAST_PLAYED("Last Played");

    val defaultsDescending: Boolean
        get() = this == DATE_ADDED || this == PLAY_COUNT || this == LAST_PLAYED

    fun nextAscendingAfterSwitchingFrom(previous: SongSortOption, previousAscending: Boolean): Boolean {
        return when {
            this.defaultsDescending -> false
            previous.defaultsDescending -> true
            else -> previousAscending
        }
    }

    fun sortSongs(songs: List<Song>, ascending: Boolean): List<Song> {
        val comparator = when (this) {
            TITLE -> compareBy<Song> { it.title.lowercase() }
            ARTIST -> compareBy<Song> { it.artist.lowercase() }
            ALBUM -> compareBy<Song> { it.album.lowercase() }
            DATE_ADDED -> compareBy<Song> { it.dateAdded ?: 0L }
            DURATION -> compareBy<Song> { it.duration }
            PLAY_COUNT -> compareBy<Song> { it.playCount }
            LAST_PLAYED -> compareBy<Song> { it.lastPlayed ?: 0L }
        }.thenBy { it.title.lowercase() }
        return if (ascending) songs.sortedWith(comparator) else songs.sortedWith(comparator).reversed()
    }
}

enum class AlbumSortOption(val title: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    YEAR("Year"),
    SONG_COUNT("Song Count")
}
