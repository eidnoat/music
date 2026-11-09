package com.afalphy.music.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.afalphy.music.MusicApplication
import com.afalphy.music.ui.adaptive.PhoneMainView
import com.afalphy.music.ui.adaptive.TabletMainView
import com.afalphy.music.ui.theme.MusicTheme

@Composable
fun AppRootView() {
    val preferences = MusicApplication.instance.preferences
    val themeSetting by preferences.appTheme.collectAsState(initial = "SYSTEM")

    val isDark = when (themeSetting) {
        "DARK" -> true
        "LIGHT" -> false
        else -> isSystemInDarkTheme()
    }

    MusicTheme(darkTheme = isDark) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val smallestWidth = minOf(maxWidth, maxHeight)
                // Canonical Android standard: sw600dp (Smallest width >= 600dp) defines Tablets / Unfolded Foldables
                if (smallestWidth >= 600.dp) {
                    TabletMainView()
                } else {
                    PhoneMainView()
                }
            }
        }
    }
}
