package com.afalphy.music.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.afalphy.music.model.Song

@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Double,
    val coverArt: String?,
    val trackNumber: Int,
    val discNumber: Int,
    val year: Int?,
    val genre: String?,
    val size: Long,
    val contentType: String?,
    val path: String?,
    val bitRate: Int?,
    val playCount: Int,
    val dateAdded: Long? = null,
    val lastPlayed: Long? = null,
    val artistId: String? = null
) {
    fun toSong(): Song = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        coverArt = coverArt,
        trackNumber = trackNumber,
        discNumber = discNumber,
        year = year,
        genre = genre,
        size = size,
        contentType = contentType,
        path = path,
        bitRate = bitRate,
        playCount = playCount,
        dateAdded = dateAdded,
        lastPlayed = lastPlayed,
        artistId = artistId
    )

    companion object {
        fun fromSong(song: Song): SongEntity = SongEntity(
            id = song.id,
            title = song.title,
            artist = song.artist,
            album = song.album,
            duration = song.duration,
            coverArt = song.coverArt,
            trackNumber = song.trackNumber,
            discNumber = song.discNumber,
            year = song.year,
            genre = song.genre,
            size = song.size,
            contentType = song.contentType,
            path = song.path,
            bitRate = song.bitRate,
            playCount = song.playCount,
            dateAdded = song.dateAdded,
            lastPlayed = song.lastPlayed,
            artistId = song.artistId
        )
    }
}
