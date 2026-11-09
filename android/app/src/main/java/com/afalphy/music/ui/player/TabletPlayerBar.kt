package com.afalphy.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afalphy.music.MusicApplication
import com.afalphy.music.model.PlayMode
import com.afalphy.music.model.PlaybackStatus
import com.afalphy.music.ui.components.CompactSlider
import com.afalphy.music.ui.components.TrackCoverView
import com.afalphy.music.ui.library.formatDuration
import com.afalphy.music.ui.theme.AppleMusicRed

@Composable
fun TabletPlayerBar(
    onExpandNowPlaying: () -> Unit,
    modifier: Modifier = Modifier
) {
    val player = MusicApplication.instance.playerController
    val currentSong by player.currentSong.collectAsState()
    val status by player.playbackStatus.collectAsState()
    val currentPosMs by player.currentPositionMs.collectAsState()
    val durationMs by player.durationMs.collectAsState()
    val volume by player.volume.collectAsState()
    val isShuffle by player.queueManager.isShuffleEnabled.collectAsState()
    val playMode by player.queueManager.playMode.collectAsState()

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubTimeMs by remember { mutableFloatStateOf(0f) }

    val song = currentSong

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f))
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val containerWidth = maxWidth
            val isWideScreen = containerWidth >= 760.dp
            val showSecondaryControls = containerWidth >= 540.dp

            val currentSeconds = if (isScrubbing) (scrubTimeMs / 1000.0) else (currentPosMs / 1000.0)
            val totalSeconds = if (durationMs > 0) (durationMs / 1000.0) else (song?.duration ?: 0.0)
            val remainingSeconds = maxOf(0.0, totalSeconds - currentSeconds)

            if (isWideScreen) {
                // Wide Landscape Layout (3 horizontal columns)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left Track Info (Max ~240dp)
                    Row(
                        modifier = Modifier
                            .widthIn(max = 240.dp)
                            .clickable(enabled = song != null) { onExpandNowPlaying() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackCoverView(
                            song = song,
                            size = 50.dp,
                            cornerRadius = 8.dp
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Text(
                                text = song?.title ?: "Not Playing",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song?.artist ?: "Select a song from library",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    // Center: Controls & Seekbar
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            IconButton(
                                onClick = { player.toggleShuffle() },
                                enabled = song != null
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shuffle,
                                    contentDescription = "Shuffle",
                                    tint = if (isShuffle) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            IconButton(
                                onClick = { player.skipToPrevious() },
                                enabled = song != null
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipPrevious,
                                    contentDescription = "Previous",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(28.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Surface(
                                onClick = { player.togglePlayPause() },
                                shape = CircleShape,
                                color = AppleMusicRed,
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (status == PlaybackStatus.LOADING) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (status == PlaybackStatus.PLAYING) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = "Play/Pause",
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            IconButton(
                                onClick = { player.skipToNext() },
                                enabled = song != null
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Next",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(28.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            IconButton(
                                onClick = { player.cycleRepeatMode() },
                                enabled = song != null
                            ) {
                                val icon = if (playMode == PlayMode.REPEAT_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat
                                val tint = if (playMode != PlayMode.SEQUENCE) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant
                                Icon(
                                    imageVector = icon,
                                    contentDescription = "Repeat",
                                    tint = tint,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Progress Slider
                        Row(
                            modifier = Modifier.fillMaxWidth(0.9f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatDuration(currentSeconds),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            CompactSlider(
                                value = if (isScrubbing) scrubTimeMs else currentPosMs.toFloat(),
                                onValueChange = {
                                    isScrubbing = true
                                    scrubTimeMs = it
                                },
                                onValueChangeFinished = {
                                    isScrubbing = false
                                    player.seekTo(scrubTimeMs.toLong())
                                },
                                range = 0f..maxOf(1f, if (durationMs > 0) durationMs.toFloat() else ((song?.duration ?: 0.0) * 1000).toFloat()),
                                activeColor = AppleMusicRed,
                                modifier = Modifier.weight(1f)
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            Text(
                                text = "-${formatDuration(remainingSeconds)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    // Right: Volume & Expand Action (~200dp)
                    Row(
                        modifier = Modifier.widthIn(max = 200.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        CompactSlider(
                            value = volume,
                            onValueChange = { player.setVolume(it) },
                            range = 0f..1f,
                            activeColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            modifier = Modifier.width(90.dp)
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        IconButton(
                            onClick = onExpandNowPlaying,
                            enabled = song != null
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fullscreen,
                                contentDescription = "Expand",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            } else {
                // Compact / Portrait Tablet Layout (2 rows: Row 1 info & controls, Row 2 full-width seekbar)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left Track Info (fills available space)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = song != null) { onExpandNowPlaying() },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TrackCoverView(
                                song = song,
                                size = 46.dp,
                                cornerRadius = 8.dp
                            )

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = song?.title ?: "Not Playing",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = song?.artist ?: "Select a song from library",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        // Right Playback Controls
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (showSecondaryControls) {
                                IconButton(
                                    onClick = { player.toggleShuffle() },
                                    enabled = song != null,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shuffle,
                                        contentDescription = "Shuffle",
                                        tint = if (isShuffle) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { player.skipToPrevious() },
                                enabled = song != null,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipPrevious,
                                    contentDescription = "Previous",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(4.dp))

                            Surface(
                                onClick = { player.togglePlayPause() },
                                shape = CircleShape,
                                color = AppleMusicRed,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (status == PlaybackStatus.LOADING) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (status == PlaybackStatus.PLAYING) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = "Play/Pause",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(4.dp))

                            IconButton(
                                onClick = { player.skipToNext() },
                                enabled = song != null,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Next",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            if (showSecondaryControls) {
                                IconButton(
                                    onClick = { player.cycleRepeatMode() },
                                    enabled = song != null,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    val icon = if (playMode == PlayMode.REPEAT_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat
                                    val tint = if (playMode != PlayMode.SEQUENCE) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = "Repeat",
                                        tint = tint,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = onExpandNowPlaying,
                                enabled = song != null,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Fullscreen,
                                    contentDescription = "Expand",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    // Row 2: Full-width Seekbar with Times
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatDuration(currentSeconds),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        CompactSlider(
                            value = if (isScrubbing) scrubTimeMs else currentPosMs.toFloat(),
                            onValueChange = {
                                isScrubbing = true
                                scrubTimeMs = it
                            },
                            onValueChangeFinished = {
                                isScrubbing = false
                                player.seekTo(scrubTimeMs.toLong())
                            },
                            range = 0f..maxOf(1f, if (durationMs > 0) durationMs.toFloat() else ((song?.duration ?: 0.0) * 1000).toFloat()),
                            activeColor = AppleMusicRed,
                            modifier = Modifier.weight(1f)
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        Text(
                            text = "-${formatDuration(remainingSeconds)}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
