package com.afalphy.music.model

enum class SongSortOption(val title: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    ALBUM("Album"),
    DURATION("Duration"),
    PLAY_COUNT("Play Count")
}

enum class AlbumSortOption(val title: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    YEAR("Year"),
    SONG_COUNT("Song Count")
}
