package com.afalphy.music

import com.afalphy.music.core.lyrics.LyricsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun testParseStandardLrc() {
        val lrc = """
            [00:10.50]First line of lyrics
            [00:20.00]Second line of lyrics
            [00:35.250]Third line of lyrics
        """.trimIndent()

        val parsed = LyricsParser.parse(lrc, 60.0)
        assertTrue(parsed.hasTimeTags)
        assertEquals(3, parsed.lines.size)

        assertEquals(10.5, parsed.lines[0].start, 0.01)
        assertEquals("First line of lyrics", parsed.lines[0].text)
        assertEquals(20.0, parsed.lines[0].end ?: 0.0, 0.01)

        assertEquals(20.0, parsed.lines[1].start, 0.01)
        assertEquals("Second line of lyrics", parsed.lines[1].text)
        assertEquals(35.25, parsed.lines[1].end ?: 0.0, 0.01)

        assertEquals(35.25, parsed.lines[2].start, 0.01)
        assertEquals("Third line of lyrics", parsed.lines[2].text)
        assertEquals(60.0, parsed.lines[2].end ?: 0.0, 0.01)
    }

    @Test
    fun testParseMultiTimestampLine() {
        val lrc = """
            [00:05.00][00:25.00]Chorus repeating line
        """.trimIndent()

        val parsed = LyricsParser.parse(lrc)
        assertTrue(parsed.hasTimeTags)
        assertEquals(2, parsed.lines.size)
        assertEquals(5.0, parsed.lines[0].start, 0.01)
        assertEquals("Chorus repeating line", parsed.lines[0].text)
        assertEquals(25.0, parsed.lines[1].start, 0.01)
        assertEquals("Chorus repeating line", parsed.lines[1].text)
    }

    @Test
    fun testParseWithOffset() {
        val lrc = """
            [offset:+1000]
            [00:10.00]Delayed line
        """.trimIndent()

        val parsed = LyricsParser.parse(lrc)
        assertEquals(1, parsed.lines.size)
        // 10s + 1s offset = 11s
        assertEquals(11.0, parsed.lines[0].start, 0.01)
    }

    @Test
    fun testParsePlainLyrics() {
        val lrc = """
            Plain line without timestamp
            Another line
        """.trimIndent()

        val parsed = LyricsParser.parse(lrc)
        assertEquals(false, parsed.hasTimeTags)
        assertEquals(2, parsed.lines.size)
        assertEquals("Plain line without timestamp", parsed.lines[0].text)
    }
}
