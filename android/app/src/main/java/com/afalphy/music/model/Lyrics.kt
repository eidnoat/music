package com.afalphy.music.model

data class LyricToken(
    val time: Double,
    val text: String
)

data class LyricLine(
    val start: Double,
    val end: Double? = null,
    val text: String,
    val tokens: List<LyricToken> = emptyList()
)

data class ParsedLyrics(
    val lines: List<LyricLine> = emptyList(),
    val hasTimeTags: Boolean = false
)
