package com.afalphy.music.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

object SecureStorage {
    private const val PREF_NAME = "music_secure_prefs"
    private const val KEY_NAVIDROME_PASSWORD = "navidrome_password"

    private fun getPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                context,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            // Fallback for edge cases / devices where Keystore has issues
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        }
    }

    fun savePassword(context: Context, password: String) {
        getPrefs(context).edit().putString(KEY_NAVIDROME_PASSWORD, password).apply()
    }

    fun getPassword(context: Context): String {
        return getPrefs(context).getString(KEY_NAVIDROME_PASSWORD, "") ?: ""
    }

    fun clear(context: Context) {
        getPrefs(context).edit().remove(KEY_NAVIDROME_PASSWORD).apply()
    }
}
