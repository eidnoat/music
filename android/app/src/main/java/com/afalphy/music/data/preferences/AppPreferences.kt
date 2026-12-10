package com.afalphy.music.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.afalphy.music.model.SongSortOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "music_preferences")

class AppPreferences(private val context: Context) {
    companion object {
        val KEY_SERVER_URL = stringPreferencesKey("navidrome_server_url")
        val KEY_USERNAME = stringPreferencesKey("navidrome_username")
        val KEY_CACHE_ENABLED = booleanPreferencesKey("audio_cache_enabled")
        val KEY_MAX_CACHE_GB = intPreferencesKey("audio_cache_max_gb")
        val KEY_WIFI_ONLY_CACHE = booleanPreferencesKey("audio_cache_wifi_only")
        val KEY_THEME = stringPreferencesKey("app_theme") // "SYSTEM", "LIGHT", "DARK"
        val KEY_SONG_SORT = stringPreferencesKey("song_sort_option")
        val KEY_SONG_SORT_ASC = booleanPreferencesKey("song_sort_asc")
    }

    val serverUrl: Flow<String> = context.dataStore.data.map { it[KEY_SERVER_URL] ?: "" }
    val username: Flow<String> = context.dataStore.data.map { it[KEY_USERNAME] ?: "" }
    val cacheEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_CACHE_ENABLED] ?: true }
    val maxCacheGB: Flow<Int> = context.dataStore.data.map { it[KEY_MAX_CACHE_GB] ?: 5 }
    val wifiOnlyCache: Flow<Boolean> = context.dataStore.data.map { it[KEY_WIFI_ONLY_CACHE] ?: false }
    val appTheme: Flow<String> = context.dataStore.data.map { it[KEY_THEME] ?: "SYSTEM" }
    val songSortOption: Flow<String> = context.dataStore.data.map { it[KEY_SONG_SORT] ?: "TITLE" }
    val songSortAsc: Flow<Boolean> = context.dataStore.data.map { it[KEY_SONG_SORT_ASC] ?: true }

    val songSortOptionEnum: Flow<SongSortOption> = context.dataStore.data.map {
        val name = it[KEY_SONG_SORT] ?: SongSortOption.TITLE.name
        try {
            SongSortOption.valueOf(name)
        } catch (_: Exception) {
            SongSortOption.TITLE
        }
    }

    suspend fun saveServerConfig(serverUrl: String, username: String) {
        context.dataStore.edit {
            it[KEY_SERVER_URL] = serverUrl
            it[KEY_USERNAME] = username
        }
    }

    suspend fun setCacheEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_CACHE_ENABLED] = enabled }
    }

    suspend fun setMaxCacheGB(sizeGB: Int) {
        val clamped = sizeGB.coerceIn(1, 20)
        context.dataStore.edit { it[KEY_MAX_CACHE_GB] = clamped }
    }

    suspend fun setWifiOnlyCache(enabled: Boolean) {
        context.dataStore.edit { it[KEY_WIFI_ONLY_CACHE] = enabled }
    }

    suspend fun setAppTheme(theme: String) {
        context.dataStore.edit { it[KEY_THEME] = theme }
    }

    suspend fun setSongSort(option: String, ascending: Boolean) {
        context.dataStore.edit {
            it[KEY_SONG_SORT] = option
            it[KEY_SONG_SORT_ASC] = ascending
        }
    }

    suspend fun setSongSort(option: SongSortOption, ascending: Boolean) {
        setSongSort(option.name, ascending)
    }
}
