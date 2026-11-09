package com.afalphy.music.model

data class Album(
    val name: String,
    val artist: String,
    val songCount: Int,
    val duration: Double,
    val coverArtId: String?,
    val year: Int?
)
