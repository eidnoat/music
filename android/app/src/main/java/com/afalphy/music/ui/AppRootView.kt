package com.afalphy.music.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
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
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // Adaptive breakpoint: >= 600dp treats as Tablet / Foldable Large Screen (canonical Android standard sw600dp)
            if (maxWidth >= 600.dp) {
                TabletMainView()
            } else {
                PhoneMainView()
            }
        }
    }
}
