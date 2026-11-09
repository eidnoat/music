package com.afalphy.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.afalphy.music.MusicApplication
import com.afalphy.music.model.Song

@Composable
fun TrackCoverView(
    coverArtId: String?,
    size: Dp? = 48.dp,
    cornerRadius: Dp = 6.dp,
    modifier: Modifier = Modifier
) {
    val navidromeClient = MusicApplication.instance.navidromeClient
    val targetSize = size ?: 240.dp
    val pixelSize = maxOf(500, (targetSize.value * 3).toInt())
    val coverUrl = remember(coverArtId, pixelSize) {
        navidromeClient.getCoverArtUrl(coverArtId, pixelSize)
    }

    val context = LocalContext.current
    val imageRequest = remember(coverUrl, coverArtId) {
        if (coverUrl.isNullOrEmpty()) null else {
            ImageRequest.Builder(context)
                .data(coverUrl)
                .apply {
                    if (!coverArtId.isNullOrEmpty()) {
                        memoryCacheKey("cover_$coverArtId")
                        diskCacheKey("cover_$coverArtId")
                    }
                }
                .crossfade(150)
                .build()
        }
    }

    val shape = RoundedCornerShape(cornerRadius)

    val baseModifier = if (size != null) {
        Modifier.size(size).then(modifier)
    } else {
        modifier
    }

    Box(
        modifier = baseModifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (imageRequest != null) {
            SubcomposeAsyncImage(
                model = imageRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size((targetSize.value * 0.45f).dp.coerceIn(18.dp, 56.dp))
                        )
                    }
                },
                error = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size((targetSize.value * 0.45f).dp.coerceIn(18.dp, 56.dp))
                        )
                    }
                }
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size((targetSize.value * 0.45f).dp.coerceIn(18.dp, 56.dp))
            )
        }
    }
}

@Composable
fun TrackCoverView(
    song: Song?,
    size: Dp? = 48.dp,
    cornerRadius: Dp = 6.dp,
    modifier: Modifier = Modifier
) {
    TrackCoverView(
        coverArtId = song?.coverArt,
        size = size,
        cornerRadius = cornerRadius,
        modifier = modifier
    )
}
