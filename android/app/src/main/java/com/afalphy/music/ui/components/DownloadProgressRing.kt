package com.afalphy.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.afalphy.music.ui.theme.AppleMusicRed

@Composable
fun DownloadProgressRing(
    progress: Double?,
    size: Dp = 16.dp,
    strokeWidth: Dp = 1.8.dp,
    color: Color = AppleMusicRed,
    modifier: Modifier = Modifier
) {
    val targetProgress = ((progress ?: 0.08).toFloat()).coerceIn(0.05f, 1.0f)
    val animatedProgress by animateFloatAsState(targetValue = targetProgress, label = "downloadProgress")

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = strokeWidth.toPx()
            val diameter = minOf(this.size.width, this.size.height) - strokePx
            val topLeft = Offset(strokePx / 2f, strokePx / 2f)
            val arcSize = Size(diameter, diameter)

            // Background circle track
            drawCircle(
                color = color.copy(alpha = 0.25f),
                radius = diameter / 2f,
                center = center,
                style = Stroke(width = strokePx)
            )

            // Progress arc starting at 12 o'clock (-90 degrees)
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = animatedProgress * 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Center square (Apple Music style stop indicator)
            val squareSide = diameter * 0.28f
            drawRect(
                color = color,
                topLeft = Offset(center.x - squareSide / 2f, center.y - squareSide / 2f),
                size = Size(squareSide, squareSide)
            )
        }
    }
}
