package com.afalphy.music.model

import kotlinx.serialization.Serializable

@Serializable
data class Song(
    val id: String,
    val title: String,
    val artist: String = "Unknown Artist",
    val album: String = "Unknown Album",
    val duration: Double = 0.0,
    val coverArt: String? = null,
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
    val year: Int? = null,
    val genre: String? = null,
    val size: Long = 0,
    val contentType: String? = null,
    val path: String? = null,
    val bitRate: Int? = null,
    val playCount: Int = 0,
    val dateAdded: Long? = null,
    val lastPlayed: Long? = null,
    val artistId: String? = null
)
