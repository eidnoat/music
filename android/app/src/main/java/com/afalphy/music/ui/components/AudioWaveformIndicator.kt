package com.afalphy.music.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.afalphy.music.ui.theme.AppleMusicRed

private data class WaveformBarSpec(
    val durationMillis: Int,
    val startOffsetMillis: Int,
    val minLevel: Float,
    val maxLevel: Float
)

private val AnimatedBarSpecs = listOf(
    WaveformBarSpec(durationMillis = 390, startOffsetMillis = 0, minLevel = 0.25f, maxLevel = 0.92f),
    WaveformBarSpec(durationMillis = 460, startOffsetMillis = 120, minLevel = 0.30f, maxLevel = 1.0f),
    WaveformBarSpec(durationMillis = 340, startOffsetMillis = 60, minLevel = 0.22f, maxLevel = 0.88f),
    WaveformBarSpec(durationMillis = 510, startOffsetMillis = 190, minLevel = 0.28f, maxLevel = 0.95f)
)

private val PausedBarLevels = floatArrayOf(0.30f, 0.80f, 0.52f, 0.28f)

/**
 * Displays a 4-bar audio waveform indicator that animates while playing
 * and renders as a static waveform when paused.
 */
@Composable
fun AudioWaveformIndicator(
    isPlaying: Boolean,
    color: Color = AppleMusicRed,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier
) {
    if (isPlaying) {
        AnimatedWaveformIndicator(
            color = color,
            size = size,
            modifier = modifier
        )
    } else {
        StaticWaveformIndicator(
            color = color,
            size = size,
            modifier = modifier
        )
    }
}

@Composable
private fun AnimatedWaveformIndicator(
    color: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "audioWaveform")
    val levels = AnimatedBarSpecs.mapIndexed { index, spec ->
        transition.animateFloat(
            initialValue = spec.minLevel,
            targetValue = spec.maxLevel,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = spec.durationMillis, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
                initialStartOffset = StartOffset(spec.startOffsetMillis)
            ),
            label = "bar${index + 1}"
        ).value
    }.toFloatArray()

    WaveformBarsCanvas(
        levels = levels,
        color = color,
        size = size,
        description = "Playing",
        modifier = modifier
    )
}

@Composable
private fun StaticWaveformIndicator(
    color: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    WaveformBarsCanvas(
        levels = PausedBarLevels,
        color = color,
        size = size,
        description = "Paused",
        modifier = modifier
    )
}

@Composable
private fun WaveformBarsCanvas(
    levels: FloatArray,
    color: Color,
    size: Dp,
    description: String,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = description }
    ) {
        val strokePx = this.size.width * 0.14f
        val horizontalInset = strokePx
        val usableWidth = (this.size.width - horizontalInset * 2f).coerceAtLeast(0f)
        val stepX = if (levels.size > 1) usableWidth / (levels.size - 1) else 0f
        val centerY = this.size.height / 2f
        val maxHalfSpan = ((this.size.height - strokePx) / 2f).coerceAtLeast(0f)

        levels.forEachIndexed { index, level ->
            val x = horizontalInset + stepX * index
            val halfHeight = maxHalfSpan * level.coerceIn(0.15f, 1f)
            drawLine(
                color = color,
                start = Offset(x, centerY - halfHeight),
                end = Offset(x, centerY + halfHeight),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }
    }
}
