package com.afalphy.music.data.api

import com.afalphy.music.model.NavidromeConfig
import com.afalphy.music.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

class NavidromeClient(
    config: NavidromeConfig = NavidromeConfig()
) {
    var config: NavidromeConfig = config
        set(value) {
            field = value
            cachedAuthParams = null
        }

    @Volatile
    private var cachedAuthParams: Map<String, String>? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun md5Hex(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun buildAuthParams(): Map<String, String> {
        val current = cachedAuthParams
        if (current != null) return current

        val salt = UUID.randomUUID().toString().take(8).lowercase()
        val combined = "${config.password}$salt"
        val token = md5Hex(combined)
        val params = mapOf(
            "u" to config.username,
            "t" to token,
            "s" to salt,
            "v" to "1.16.1",
            "c" to "musicAndroid",
            "f" to "json"
        )
        cachedAuthParams = params
        return params
    }

    private fun cleanBaseUrl(): String {
        var base = config.serverUrl.trim()
        if (base.endsWith("/")) {
            base = base.dropLast(1)
        }
        return base
    }

    private suspend fun request(endpoint: String, extraParams: Map<String, String> = emptyMap()): JSONObject {
        return withContext(Dispatchers.IO) {
            val baseUrl = cleanBaseUrl()
            val fullUrl = "$baseUrl$endpoint"
            val httpUrlBuilder = fullUrl.toHttpUrlOrNull()?.newBuilder()
                ?: throw IllegalArgumentException("Invalid server URL: $fullUrl")

            buildAuthParams().forEach { (k, v) -> httpUrlBuilder.addQueryParameter(k, v) }
            extraParams.forEach { (k, v) -> httpUrlBuilder.addQueryParameter(k, v) }

            val url = httpUrlBuilder.build()
            val request = Request.Builder().url(url).build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP error code: ${response.code}")
                }
                val bodyStr = response.body?.string() ?: throw IllegalStateException("Empty response body")
                val rootJson = JSONObject(bodyStr)
                val subsonic = rootJson.optJSONObject("subsonic-response")
                    ?: throw IllegalStateException("Invalid Subsonic JSON response")

                val status = subsonic.optString("status")
                if (status != "ok") {
                    val errorObj = subsonic.optJSONObject("error")
                    val msg = errorObj?.optString("message") ?: "Unknown Subsonic error"
                    throw IllegalStateException(msg)
                }
                subsonic
            }
        }
    }

    suspend fun ping(): Result<Boolean> = runCatching {
        val resp = request("/rest/ping.view")
        resp.optString("status") == "ok"
    }

    internal fun parseSong(dict: JSONObject): Song? {
        val id = dict.optString("id")
        if (id.isEmpty()) return null
        val title = dict.optString("title", "Unknown Title")
        val artist = dict.optString("artist", "Unknown Artist")
        val album = dict.optString("album", "Unknown Album")
        val duration = dict.optDouble("duration", 0.0)
        val coverArt = dict.optString("coverArt").takeIf { it.isNotEmpty() }
        val track = dict.optInt("track", 0)
        val discNumber = dict.optInt("discNumber", 1)
        val year = if (dict.has("year")) dict.optInt("year") else null
        val genre = dict.optString("genre").takeIf { it.isNotEmpty() }
        val size = dict.optLong("size", 0L)
        val contentType = dict.optString("contentType").takeIf { it.isNotEmpty() }
        val path = dict.optString("path").takeIf { it.isNotEmpty() }
        val bitRate = if (dict.has("bitRate")) dict.optInt("bitRate") else null
        val playCount = dict.optInt("playCount", 0)
        val artistId = dict.optString("artistId").takeIf { it.isNotEmpty() }

        val rawDate = dict.opt("created")?.takeIf { it != JSONObject.NULL }
            ?: dict.opt("createdAt")?.takeIf { it != JSONObject.NULL }
            ?: dict.opt("dateAdded")?.takeIf { it != JSONObject.NULL }
            ?: dict.opt("birthTime")?.takeIf { it != JSONObject.NULL }
        val dateAdded = parseDateToMillis(rawDate)

        val rawLastPlayed = dict.opt("played")?.takeIf { it != JSONObject.NULL }
            ?: dict.opt("lastPlayed")?.takeIf { it != JSONObject.NULL }
        val lastPlayed = parseDateToMillis(rawLastPlayed)

        return Song(
            id = id,
            title = title,
            artist = artist,
            album = album,
            duration = duration,
            coverArt = coverArt,
            trackNumber = track,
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
    }

    companion object {
        fun parseDateToMillis(rawValue: Any?): Long? {
            if (rawValue == null || rawValue == org.json.JSONObject.NULL) return null
            if (rawValue is Number) {
                val num = rawValue.toLong()
                return if (num > 10_000_000_000L) num else num * 1000L
            }
            val str = rawValue.toString().trim()
            if (str.isEmpty()) return null

            str.toLongOrNull()?.let { num ->
                return if (num > 10_000_000_000L) num else num * 1000L
            }

            return try {
                val normalized = if (str.endsWith("Z") || str.contains("+") || (str.lastIndexOf('-') > 8)) {
                    str
                } else {
                    "${str}Z"
                }
                java.time.Instant.parse(normalized).toEpochMilli()
            } catch (_: Exception) {
                try {
                    java.time.OffsetDateTime.parse(str).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    try {
                        val cleaned = str.replace(" ", "T")
                        java.time.LocalDateTime.parse(cleaned).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }
    }

    suspend fun getSongs(size: Int = 500, offset: Int = 0): Result<List<Song>> = runCatching {
        val resp = request(
            "/rest/search3.view",
            mapOf(
                "query" to "",
                "albumCount" to "0",
                "artistCount" to "0",
                "songCount" to size.toString(),
                "songOffset" to offset.toString()
            )
        )
        val searchResult = resp.optJSONObject("searchResult3") ?: return@runCatching emptyList()
        val songArray = searchResult.optJSONArray("song") ?: return@runCatching emptyList()
        val songs = mutableListOf<Song>()
        for (i in 0 until songArray.length()) {
            val obj = songArray.optJSONObject(i) ?: continue
            parseSong(obj)?.let { songs.add(it) }
        }
        songs
    }

    suspend fun getAllSongs(
        batchSize: Int = 1000,
        onProgress: (Int) -> Unit = {}
    ): Result<List<Song>> = runCatching {
        val allSongs = mutableListOf<Song>()
        val seenIds = mutableSetOf<String>()
        var offset = 0

        while (true) {
            val batchResult = getSongs(size = batchSize, offset = offset)
            val batch = batchResult.getOrThrow()
            if (batch.isEmpty()) break

            val newSongs = batch.filter { seenIds.add(it.id) }
            allSongs.addAll(newSongs)
            onProgress(allSongs.size)

            if (batch.size < batchSize || newSongs.isEmpty()) break
            offset += batch.size
        }
        allSongs
    }

    fun getCoverArtUrl(id: String?, size: Int? = 500): String? {
        if (id.isNullOrEmpty() || config.serverUrl.isEmpty()) return null
        val baseUrl = cleanBaseUrl()
        val httpUrlBuilder = "$baseUrl/rest/getCoverArt.view".toHttpUrlOrNull()?.newBuilder() ?: return null
        httpUrlBuilder.addQueryParameter("id", id)
        if (size != null) {
            httpUrlBuilder.addQueryParameter("size", size.toString())
        }
        buildAuthParams().forEach { (k, v) -> httpUrlBuilder.addQueryParameter(k, v) }
        return httpUrlBuilder.build().toString()
    }

    suspend fun getArtists(): Result<List<NavidromeArtist>> = runCatching {
        val resp = request("/rest/getArtists.view")
        val artistsObj = resp.optJSONObject("artists") ?: return@runCatching emptyList()
        val list = mutableListOf<NavidromeArtist>()

        fun parseArtistObj(artObj: JSONObject) {
            val id = artObj.optString("id")
            val name = artObj.optString("name")
            val coverArt = artObj.optString("coverArt").takeIf { it.isNotEmpty() }
            val artistImageUrl = artObj.optString("artistImageUrl").takeIf { it.isNotEmpty() }
            val albumCount = artObj.optInt("albumCount", 0)
            if (id.isNotEmpty() || name.isNotEmpty()) {
                list.add(
                    NavidromeArtist(
                        id = id,
                        name = name,
                        coverArt = coverArt,
                        artistImageUrl = artistImageUrl,
                        albumCount = albumCount
                    )
                )
            }
        }

        val indexArray = artistsObj.optJSONArray("index")
        if (indexArray != null) {
            for (i in 0 until indexArray.length()) {
                val idxObj = indexArray.optJSONObject(i) ?: continue
                val artArray = idxObj.optJSONArray("artist")
                if (artArray != null) {
                    for (j in 0 until artArray.length()) {
                        val artObj = artArray.optJSONObject(j) ?: continue
                        parseArtistObj(artObj)
                    }
                } else {
                    val singleArt = idxObj.optJSONObject("artist")
                    if (singleArt != null) {
                        parseArtistObj(singleArt)
                    }
                }
            }
        } else {
            val artArray = artistsObj.optJSONArray("artist")
            if (artArray != null) {
                for (i in 0 until artArray.length()) {
                    val artObj = artArray.optJSONObject(i) ?: continue
                    parseArtistObj(artObj)
                }
            } else {
                val singleArt = artistsObj.optJSONObject("artist")
                if (singleArt != null) {
                    parseArtistObj(singleArt)
                }
            }
        }
        list
    }

    fun getArtistImageUrl(
        artistImageUrl: String?,
        coverArtId: String?,
        artistId: String?,
        size: Int? = 500
    ): String? {
        if (!artistImageUrl.isNullOrEmpty()) {
            if (artistImageUrl.startsWith("http://") || artistImageUrl.startsWith("https://")) {
                val baseUrl = cleanBaseUrl()
                if (baseUrl.isNotEmpty() && artistImageUrl.startsWith(baseUrl) && !artistImageUrl.contains("u=")) {
                    val httpUrlBuilder = artistImageUrl.toHttpUrlOrNull()?.newBuilder()
                    if (httpUrlBuilder != null) {
                        buildAuthParams().forEach { (k, v) -> httpUrlBuilder.addQueryParameter(k, v) }
                        return httpUrlBuilder.build().toString()
                    }
                }
                return artistImageUrl
            } else if (artistImageUrl.startsWith("/")) {
                val baseUrl = cleanBaseUrl()
                if (baseUrl.isNotEmpty()) {
                    val fullUrl = "$baseUrl$artistImageUrl"
                    val httpUrlBuilder = fullUrl.toHttpUrlOrNull()?.newBuilder()
                    if (httpUrlBuilder != null) {
                        if (!fullUrl.contains("u=")) {
                            buildAuthParams().forEach { (k, v) -> httpUrlBuilder.addQueryParameter(k, v) }
                        }
                        return httpUrlBuilder.build().toString()
                    }
                }
            }
        }

        if (!coverArtId.isNullOrEmpty()) {
            return getCoverArtUrl(coverArtId, size)
        }

        if (!artistId.isNullOrEmpty()) {
            return getCoverArtUrl(artistId, size)
        }

        return null
    }

    fun getStreamUrl(songId: String): String? {
        if (songId.isEmpty() || config.serverUrl.isEmpty()) return null
        val baseUrl = cleanBaseUrl()
        val httpUrlBuilder = "$baseUrl/rest/stream.view".toHttpUrlOrNull()?.newBuilder() ?: return null
        httpUrlBuilder.addQueryParameter("id", songId)
        buildAuthParams().forEach { (k, v) -> httpUrlBuilder.addQueryParameter(k, v) }
        return httpUrlBuilder.build().toString()
    }

    fun getDownloadUrl(songId: String): String? {
        if (songId.isEmpty() || config.serverUrl.isEmpty()) return null
        val baseUrl = cleanBaseUrl()
        val httpUrlBuilder = "$baseUrl/rest/download.view".toHttpUrlOrNull()?.newBuilder() ?: return null
        httpUrlBuilder.addQueryParameter("id", songId)
        buildAuthParams().forEach { (k, v) -> httpUrlBuilder.addQueryParameter(k, v) }
        return httpUrlBuilder.build().toString()
    }

    suspend fun getLyrics(songId: String): Result<String?> = runCatching {
        // Try getLyricsBySongId.view first (supports structured lyrics)
        try {
            val resp = request("/rest/getLyricsBySongId.view", mapOf("id" to songId))
            val lyricsList = resp.optJSONObject("lyricsList")
            val structuredLyrics = lyricsList?.optJSONArray("structuredLyrics")
            if (structuredLyrics != null && structuredLyrics.length() > 0) {
                val first = structuredLyrics.optJSONObject(0)
                val lineArray = first?.optJSONArray("line")
                if (lineArray != null && lineArray.length() > 0) {
                    val lrcLines = mutableListOf<String>()
                    for (i in 0 until lineArray.length()) {
                        val lineObj = lineArray.optJSONObject(i) ?: continue
                        val value = lineObj.optString("value")
                        if (lineObj.has("start")) {
                            val startMs = lineObj.optLong("start")
                            val min = (startMs / 1000) / 60
                            val sec = (startMs / 1000) % 60
                            val ms = startMs % 1000
                            lrcLines.add(String.format("[%02d:%02d.%03d]%s", min, sec, ms, value))
                        } else {
                            lrcLines.add(value)
                        }
                    }
                    if (lrcLines.isNotEmpty()) {
                        return@runCatching lrcLines.joinToString("\n")
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to getLyrics.view
        }

        val resp = request("/rest/getLyrics.view", mapOf("id" to songId))
        val lyricsObj = resp.optJSONObject("lyrics")
        lyricsObj?.optString("content")?.takeIf { it.isNotEmpty() }
    }

    suspend fun scrobble(songId: String, submission: Boolean = true): Result<Unit> = runCatching {
        val timestampMs = System.currentTimeMillis().toString()
        request(
            "/rest/scrobble.view",
            mapOf(
                "id" to songId,
                "time" to timestampMs,
                "submission" to submission.toString()
            )
        )
        Unit
    }
}

data class NavidromeArtist(
    val id: String,
    val name: String,
    val coverArt: String? = null,
    val artistImageUrl: String? = null,
    val albumCount: Int = 0
)
