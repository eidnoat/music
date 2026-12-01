package com.afalphy.music.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatQuote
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afalphy.music.MusicApplication
import com.afalphy.music.model.PlayMode
import com.afalphy.music.model.PlaybackStatus
import com.afalphy.music.ui.components.CompactSlider
import com.afalphy.music.ui.components.TrackCoverView
import com.afalphy.music.ui.library.formatDuration
import com.afalphy.music.ui.theme.AppleMusicRed
import kotlin.math.roundToInt

@Composable
fun NowPlayingSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isModalCard: Boolean = false
) {
    val player = MusicApplication.instance.playerController
    val currentSong by player.currentSong.collectAsState()
    val status by player.playbackStatus.collectAsState()
    val currentPosMs by player.currentPositionMs.collectAsState()
    val durationMs by player.durationMs.collectAsState()
    val volume by player.volume.collectAsState()
    val parsedLyrics by player.parsedLyrics.collectAsState()
    val activeLyricIndex by player.activeLyricIndex.collectAsState()
    val isShuffle by player.queueManager.isShuffleEnabled.collectAsState()
    val playMode by player.queueManager.playMode.collectAsState()

    var showLyrics by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubTimeMs by remember { mutableFloatStateOf(0f) }

    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    val animatedDragOffsetY by animateFloatAsState(
        targetValue = dragOffsetY,
        animationSpec = if (isDragging) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "sheetDragOffset"
    )

    val song = currentSong ?: return

    val currentSeconds = if (isScrubbing) (scrubTimeMs / 1000.0) else (currentPosMs / 1000.0)
    val totalSeconds = if (durationMs > 0) (durationMs / 1000.0) else song.duration
    val remainingSeconds = maxOf(0.0, totalSeconds - currentSeconds)

    val isPlaying = status == PlaybackStatus.PLAYING
    val coverScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.88f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 300f),
        label = "coverScale"
    )

    // Stationary outer container receives vertical drag gestures so moving the card never shifts pointer coordinates.
    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { isDragging = true },
                    onVerticalDrag = { _, dragAmount ->
                        dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                    },
                    onDragEnd = {
                        isDragging = false
                        if (dragOffsetY > 160f) {
                            onDismiss()
                        } else {
                            dragOffsetY = 0f
                        }
                    },
                    onDragCancel = {
                        isDragging = false
                        dragOffsetY = 0f
                    }
                )
            }
    ) {
        val cardShape = if (isModalCard) RoundedCornerShape(24.dp) else RectangleShape
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, animatedDragOffsetY.roundToInt().coerceAtLeast(0)) }
                .then(if (isModalCard) Modifier.shadow(elevation = 24.dp, shape = cardShape) else Modifier)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isModalCard) {
                            Modifier.padding(horizontal = 24.dp, vertical = 14.dp)
                        } else {
                            Modifier
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .padding(horizontal = 24.dp)
                                .padding(top = 8.dp, bottom = 20.dp)
                        }
                    ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Drag handle grabber bar
                Box(
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                        .padding(vertical = 6.dp, horizontal = 24.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 36.dp, height = 5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

            // Center Artwork or Lyrics
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (showLyrics) {
                    SyncedLyricsView(
                        lyrics = parsedLyrics,
                        activeLineIndex = activeLyricIndex,
                        onLineClick = { timestamp ->
                            player.seekTo((timestamp * 1000).toLong())
                        }
                    )
                } else {
                    TrackCoverView(
                        song = song,
                        size = null,
                        cornerRadius = 16.dp,
                        modifier = Modifier
                            .scale(coverScale)
                            .sizeIn(maxWidth = 320.dp, maxHeight = 320.dp)
                            .fillMaxWidth(0.85f)
                            .aspectRatio(1f)
                            .shadow(elevation = if (isPlaying) 20.dp else 6.dp, shape = RoundedCornerShape(16.dp))
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Title & Artist
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val subtitle = buildString {
                        append(song.artist)
                        if (song.album.isNotBlank()) {
                            if (isNotEmpty()) append(" — ")
                            append(song.album)
                        }
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 15.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (song.playCount > 0) Modifier.weight(1f, fill = false) else Modifier
                        )
                    }
                    if (song.playCount > 0) {
                        if (subtitle.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = if (subtitle.isNotEmpty()) "• ${song.playCount} plays" else "${song.playCount} plays",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                fontSize = 13.sp
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Seekbar & Times
            Column(modifier = Modifier.fillMaxWidth()) {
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
                    range = 0f..maxOf(1f, if (durationMs > 0) durationMs.toFloat() else (song.duration * 1000).toFloat()),
                    activeColor = AppleMusicRed,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatDuration(currentSeconds),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "-${formatDuration(remainingSeconds)}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Playback Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Shuffle
                IconButton(onClick = { player.toggleShuffle() }) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (isShuffle) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Previous
                IconButton(
                    onClick = { player.skipToPrevious() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(36.dp)
                    )
                }

                // Play / Pause (Big Circular Button)
                Surface(
                    onClick = { player.togglePlayPause() },
                    shape = CircleShape,
                    color = AppleMusicRed,
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (status == PlaybackStatus.LOADING) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 3.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (status == PlaybackStatus.PLAYING) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (status == PlaybackStatus.PLAYING) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }
                }

                // Next
                IconButton(
                    onClick = { player.skipToNext() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(36.dp)
                    )
                }

                // Repeat
                IconButton(onClick = { player.cycleRepeatMode() }) {
                    val icon = when (playMode) {
                        PlayMode.REPEAT_ONE -> Icons.Default.RepeatOne
                        else -> Icons.Default.Repeat
                    }
                    val tint = if (playMode != PlayMode.SEQUENCE) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant
                    Icon(
                        imageVector = icon,
                        contentDescription = "Repeat",
                        tint = tint
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Volume bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.VolumeDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                CompactSlider(
                    value = volume,
                    onValueChange = { player.setVolume(it) },
                    range = 0f..1f,
                    activeColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Icon(
                    imageVector = Icons.Default.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Bottom Accessories: Lyrics toggle & Queue toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { showLyrics = !showLyrics },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (showLyrics) AppleMusicRed.copy(alpha = 0.15f) else Color.Transparent)
                ) {
                    Icon(
                        imageVector = Icons.Default.FormatQuote,
                        contentDescription = "Lyrics",
                        tint = if (showLyrics) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = { showQueue = true },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (showQueue) AppleMusicRed.copy(alpha = 0.15f) else Color.Transparent)
                ) {
                    Icon(
                        imageVector = Icons.Default.QueueMusic,
                        contentDescription = "Queue",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    }
                }
            }
        }
    }

    if (showQueue) {
        PlayQueueSheet(onDismiss = { showQueue = false })
    }
}
