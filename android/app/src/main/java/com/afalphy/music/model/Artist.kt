package com.afalphy.music.model

data class Artist(
    val id: String? = null,
    val name: String,
    val albumCount: Int,
    val songCount: Int,
    val coverArtId: String? = null,
    val artistImageUrl: String? = null,
    val fallbackCoverArtId: String? = null
)
