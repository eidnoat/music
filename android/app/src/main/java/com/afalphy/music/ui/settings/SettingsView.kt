package com.afalphy.music.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afalphy.music.MusicApplication
import com.afalphy.music.data.db.SongEntity
import com.afalphy.music.data.security.SecureStorage
import com.afalphy.music.model.NavidromeConfig
import com.afalphy.music.ui.theme.AppleMusicRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsView(
    modifier: Modifier = Modifier
) {
    val app = MusicApplication.instance
    val client = app.navidromeClient
    val preferences = app.preferences
    val cacheManager = app.cacheManager
    val database = app.database
    val scope = rememberCoroutineScope()

    var serverUrl by remember { mutableStateOf(client.config.serverUrl) }
    var username by remember { mutableStateOf(client.config.username) }
    var password by remember { mutableStateOf(client.config.password) }

    var isConnected by remember { mutableStateOf(client.config.hasValidCredentials) }
    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var isSyncing by remember { mutableStateOf(false) }
    var syncMessage by remember { mutableStateOf<String?>(null) }

    val cacheEnabled by preferences.cacheEnabled.collectAsState(initial = true)
    val cacheWifiOnly by preferences.cacheWifiOnly.collectAsState(initial = true)
    val maxCacheGB by preferences.maxCacheGB.collectAsState(initial = 5)
    val currentCacheBytes by cacheManager.currentCacheSizeBytes.collectAsState()
    val appTheme by preferences.appTheme.collectAsState(initial = "SYSTEM")

    val scrollState = rememberScrollState()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(16.dp)
        ) {
        // Section: Navidrome Server
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Subsonic Server",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (isConnected) Color.Green else Color.Gray.copy(alpha = 0.5f))
            )
        }

        Text(
            text = "Connect to your self-hosted Subsonic server to stream and sync your music library.",
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            ),
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
        )

        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("Server URL") },
            placeholder = { Text("https://music.example.com") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    isTesting = true
                    testResult = null
                    scope.launch {
                        val newConfig = NavidromeConfig(serverUrl.trim(), username.trim(), password)
                        client.config = newConfig
                        preferences.saveServerConfig(newConfig.serverUrl, newConfig.username)
                        SecureStorage.savePassword(app, newConfig.password)

                        val res = client.ping()
                        isTesting = false
                        if (res.isSuccess && res.getOrNull() == true) {
                            isConnected = true
                            testResult = "Connection successful!"
                        } else {
                            isConnected = false
                            testResult = res.exceptionOrNull()?.message ?: "Connection failed"
                        }
                    }
                },
                enabled = !isTesting && serverUrl.isNotBlank() && username.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AppleMusicRed)
            ) {
                if (isTesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text("Save & Test Connection")
            }

            Spacer(modifier = Modifier.width(12.dp))

            if (isConnected) {
                OutlinedButton(
                    onClick = {
                        isSyncing = true
                        syncMessage = "Starting sync..."
                        scope.launch {
                            val result = client.getAllSongs { count ->
                                syncMessage = "Fetched $count tracks..."
                            }
                            if (result.isSuccess) {
                                val songs = result.getOrThrow()
                                val existingById = database.songDao().getAllSongsSnapshot().associateBy { it.id }
                                val entities = songs.map { song ->
                                    val existing = existingById[song.id]
                                    val mergedLastPlayed = listOfNotNull(song.lastPlayed, existing?.lastPlayed).maxOrNull()
                                    val mergedPlayCount = maxOf(song.playCount, existing?.playCount ?: 0)
                                    SongEntity.fromSong(
                                        song.copy(
                                            playCount = mergedPlayCount,
                                            lastPlayed = mergedLastPlayed
                                        )
                                    )
                                }
                                database.songDao().replaceAll(entities)
                                syncMessage = "Synced ${songs.size} tracks successfully!"
                            } else {
                                syncMessage = "Sync failed: ${result.exceptionOrNull()?.message}"
                            }
                            isSyncing = false
                        }
                    },
                    enabled = !isSyncing
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = AppleMusicRed,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text("Sync All Tracks")
                }
            }
        }

        testResult?.let { msg ->
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isConnected) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = if (isConnected) Color.Green else Color.Red,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = msg,
                    fontSize = 12.sp,
                    color = if (isConnected) Color.Green else Color.Red
                )
            }
        }

        syncMessage?.let { msg ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = msg,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

        // Section: Audio Cache
        Text(
            text = "Audio Cache",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp)
        )

        Text(
            text = "Songs you play are saved to local disk while they stream (playback and caching share one download) for faster replay and offline listening.",
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            ),
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Enable audio caching",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = cacheEnabled,
                onCheckedChange = {
                    scope.launch {
                        preferences.setCacheEnabled(it)
                        cacheManager.isEnabled = it
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = AppleMusicRed
                )
            )
        }

        if (cacheEnabled) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-cache on Wi-Fi only",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Don't pull whole tracks ahead for caching on cellular or metered networks. Manual downloads are not affected.",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
                Switch(
                    checked = cacheWifiOnly,
                    onCheckedChange = {
                        scope.launch {
                            preferences.setCacheWifiOnly(it)
                            cacheManager.wifiOnlyAutoCache = it
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = AppleMusicRed
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Max Cache Size:",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "$maxCacheGB GB",
                    fontWeight = FontWeight.Bold,
                    color = AppleMusicRed
                )
            }

            Slider(
                value = maxCacheGB.toFloat(),
                onValueChange = {
                    scope.launch {
                        preferences.setMaxCacheGB(it.toInt())
                        cacheManager.maxSizeGB = it.toInt()
                    }
                },
                valueRange = 1f..20f,
                steps = 18,
                colors = SliderDefaults.colors(
                    thumbColor = AppleMusicRed,
                    activeTrackColor = AppleMusicRed
                ),
                modifier = Modifier.fillMaxWidth()
            )

            val usedMB = currentCacheBytes / (1024 * 1024)
            Text(
                text = "Current disk usage: $usedMB MB",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = { cacheManager.clearAll() }
            ) {
                Text("Clear Audio Cache")
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

        // Section: Appearance
        Text(
            text = "Appearance",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp)
        )

        Text(
            text = "Choose between Light mode, Dark mode, or follow system theme.",
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            ),
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
        )

        Row {
            listOf("SYSTEM" to "System", "LIGHT" to "Light", "DARK" to "Dark").forEach { (key, label) ->
                val isSelected = appTheme == key
                Button(
                    onClick = {
                        scope.launch { preferences.setAppTheme(key) }
                    },
                    colors = if (isSelected) {
                        ButtonDefaults.buttonColors(containerColor = AppleMusicRed)
                    } else {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    },
                    modifier = Modifier.padding(end = 8.dp)
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(40.dp))
    }
}
}
