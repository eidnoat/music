package com.afalphy.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.afalphy.music.MusicApplication
import com.afalphy.music.model.Artist

@Composable
fun ArtistAvatarView(
    artist: Artist?,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val navidromeClient = MusicApplication.instance.navidromeClient
    val pixelSize = (size.value * 3).toInt()

    val primaryUrl = remember(artist) {
        artist?.let {
            navidromeClient.getArtistImageUrl(
                artistImageUrl = it.artistImageUrl,
                coverArtId = it.coverArtId,
                artistId = it.id,
                size = pixelSize
            )
        }
    }

    val fallbackUrl = remember(artist) {
        artist?.fallbackCoverArtId?.let {
            navidromeClient.getCoverArtUrl(it, pixelSize)
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (!primaryUrl.isNullOrEmpty()) {
            SubcomposeAsyncImage(
                model = primaryUrl,
                contentDescription = artist?.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape),
                loading = {
                    ArtistPlaceholder(size = size)
                },
                error = {
                    if (!fallbackUrl.isNullOrEmpty() && fallbackUrl != primaryUrl) {
                        SubcomposeAsyncImage(
                            model = fallbackUrl,
                            contentDescription = artist?.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(size)
                                .clip(CircleShape),
                            loading = { ArtistPlaceholder(size = size) },
                            error = { ArtistPlaceholder(size = size) }
                        )
                    } else {
                        ArtistPlaceholder(size = size)
                    }
                }
            )
        } else if (!fallbackUrl.isNullOrEmpty()) {
            SubcomposeAsyncImage(
                model = fallbackUrl,
                contentDescription = artist?.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape),
                loading = { ArtistPlaceholder(size = size) },
                error = { ArtistPlaceholder(size = size) }
            )
        } else {
            ArtistPlaceholder(size = size)
        }
    }
}

@Composable
private fun ArtistPlaceholder(size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(size * 0.55f)
        )
    }
}
