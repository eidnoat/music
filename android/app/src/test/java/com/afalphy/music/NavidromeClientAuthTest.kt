package com.afalphy.music

import com.afalphy.music.data.api.NavidromeClient
import com.afalphy.music.model.NavidromeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavidromeClientAuthTest {

    @Test
    fun testBuildAuthParams() {
        val config = NavidromeConfig(
            serverUrl = "https://music.example.com",
            username = "testuser",
            password = "secretpassword"
        )
        val client = NavidromeClient(config)
        val params = client.buildAuthParams()

        assertEquals("testuser", params["u"])
        assertEquals("1.16.1", params["v"])
        assertEquals("musicAndroid", params["c"])
        assertEquals("json", params["f"])

        val salt = params["s"]
        assertNotNull(salt)
        assertEquals(8, salt!!.length)

        val token = params["t"]
        assertNotNull(token)
        assertEquals(32, token!!.length) // 32 hex chars for MD5
    }

    @Test
    fun testUrlGeneration() {
        val config = NavidromeConfig(
            serverUrl = "https://music.example.com/",
            username = "testuser",
            password = "pwd"
        )
        val client = NavidromeClient(config)

        val streamUrl = client.getStreamUrl("song-123")
        assertNotNull(streamUrl)
        assertTrue(streamUrl!!.startsWith("https://music.example.com/rest/stream.view?"))
        assertTrue(streamUrl.contains("id=song-123"))
        assertTrue(streamUrl.contains("u=testuser"))

        val coverUrl = client.getCoverArtUrl("art-456", 300)
        assertNotNull(coverUrl)
        assertTrue(coverUrl!!.startsWith("https://music.example.com/rest/getCoverArt.view?"))
        assertTrue(coverUrl.contains("id=art-456"))
        assertTrue(coverUrl.contains("size=300"))
    }

    @Test
    fun testParseDateToMillis() {
        // ISO8601 with Z
        val dateIsoZ = NavidromeClient.parseDateToMillis("2023-08-15T10:30:00Z")
        assertNotNull(dateIsoZ)
        assertTrue(dateIsoZ!! > 0)

        // ISO8601 with fractional seconds
        val dateFraction = NavidromeClient.parseDateToMillis("2023-08-15T10:30:00.123Z")
        assertNotNull(dateFraction)
        assertEquals(dateIsoZ + 123, dateFraction!!)

        // Standard Subsonic date format with space
        val dateSpace = NavidromeClient.parseDateToMillis("2023-08-15 10:30:00")
        assertNotNull(dateSpace)
        assertEquals(dateIsoZ, dateSpace!!)

        // Numeric milliseconds timestamp
        val dateMillis = NavidromeClient.parseDateToMillis(1692095400000L)
        assertNotNull(dateMillis)
        assertEquals(1692095400000L, dateMillis!!)
    }
}
