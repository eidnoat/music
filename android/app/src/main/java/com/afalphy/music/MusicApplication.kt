package com.afalphy.music

import android.app.Application
import com.afalphy.music.core.audio.AudioPlayerController
import com.afalphy.music.data.api.NavidromeClient
import com.afalphy.music.data.cache.SongCacheManager
import com.afalphy.music.data.db.AppDatabase
import com.afalphy.music.data.preferences.AppPreferences
import com.afalphy.music.data.security.SecureStorage
import com.afalphy.music.model.NavidromeConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MusicApplication : Application() {
    lateinit var database: AppDatabase private set
    lateinit var preferences: AppPreferences private set
    lateinit var navidromeClient: NavidromeClient private set
    lateinit var cacheManager: SongCacheManager private set
    lateinit var playerController: AudioPlayerController private set

    private val applicationScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        instance = this

        database = AppDatabase.getInstance(this)
        preferences = AppPreferences(this)
        navidromeClient = NavidromeClient()
        cacheManager = SongCacheManager(this, navidromeClient)
        playerController = AudioPlayerController(this, navidromeClient, cacheManager, database)

        // Load saved server configuration from DataStore and SecureStorage
        applicationScope.launch {
            val serverUrl = preferences.serverUrl.first()
            val username = preferences.username.first()
            val password = SecureStorage.getPassword(this@MusicApplication)
            navidromeClient.config = NavidromeConfig(serverUrl, username, password)

            val cacheEnabled = preferences.cacheEnabled.first()
            val maxGb = preferences.maxCacheGB.first()
            val wifiOnly = preferences.wifiOnlyCache.first()
            cacheManager.isEnabled = cacheEnabled
            cacheManager.maxSizeGB = maxGb
            cacheManager.wifiOnlyDownloads = wifiOnly
        }
    }

    companion object {
        lateinit var instance: MusicApplication
            private set
    }
}
