package com.afalphy.music.core.lyrics

import com.afalphy.music.model.LyricLine
import com.afalphy.music.model.LyricToken
import com.afalphy.music.model.ParsedLyrics
import java.util.regex.Pattern

object LyricsParser {
    private val offsetPattern = Pattern.compile("^\\[offset:\\s*([+-]?\\d+)\\s*]", Pattern.CASE_INSENSITIVE)
    private val tagPattern = Pattern.compile("[\\[<]\\s*(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\s*[]>]([^\\[<]*)")

    fun parse(lrcContent: String, songDuration: Double? = null): ParsedLyrics {
        val rawLines = lrcContent.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (rawLines.isEmpty()) {
            return ParsedLyrics(lines = listOf(LyricLine(start = 0.0, text = "No lyrics available")), hasTimeTags = false)
        }

        var parsedOffset = 0.0
        val rawParsed = mutableListOf<Pair<List<Double>, String>>()

        for (line in rawLines) {
            val offsetMatcher = offsetPattern.matcher(line)
            if (offsetMatcher.find()) {
                val msStr = offsetMatcher.group(1)
                val ms = msStr?.toIntOrNull() ?: 0
                parsedOffset = ms / 1000.0
                continue
            }

            val tagMatcher = tagPattern.matcher(line)
            val timestamps = mutableListOf<Double>()
            var lastEnd = 0
            val lineBuilder = StringBuilder()

            while (tagMatcher.find()) {
                val min = tagMatcher.group(1)?.toIntOrNull() ?: 0
                val sec = tagMatcher.group(2)?.toIntOrNull() ?: 0
                val fracStr = tagMatcher.group(3)
                val frac = if (fracStr != null) {
                    val divisor = when (fracStr.length) {
                        1 -> 10.0
                        2 -> 100.0
                        else -> 1000.0
                    }
                    (fracStr.toIntOrNull() ?: 0) / divisor
                } else 0.0

                val time = (min * 60 + sec + frac) + parsedOffset
                timestamps.add(maxOf(0.0, time))

                val content = tagMatcher.group(4) ?: ""
                lineBuilder.append(content)
                lastEnd = tagMatcher.end()
            }

            if (timestamps.isNotEmpty()) {
                val trailing = line.substring(lastEnd).trim()
                if (trailing.isNotEmpty()) {
                    lineBuilder.append(trailing)
                }
                rawParsed.add(timestamps to lineBuilder.toString().trim())
            }
        }

        if (rawParsed.isEmpty()) {
            val plainLines = rawLines.map { LyricLine(start = 0.0, text = it) }
            return ParsedLyrics(lines = plainLines, hasTimeTags = false)
        }

        // Expand multi-timestamp lines and sort chronologically
        val expanded = mutableListOf<LyricLine>()
        for ((times, text) in rawParsed) {
            for (t in times) {
                expanded.add(LyricLine(start = t, text = text))
            }
        }
        expanded.sortBy { it.start }

        // Compute end times based on next line start
        val result = mutableListOf<LyricLine>()
        for (i in expanded.indices) {
            val cur = expanded[i]
            val nextStart = if (i + 1 < expanded.size) expanded[i + 1].start else songDuration
            val computedEnd = nextStart?.let { maxOf(cur.start, it) }
            result.add(cur.copy(end = computedEnd))
        }

        return ParsedLyrics(lines = result, hasTimeTags = true)
    }
}
