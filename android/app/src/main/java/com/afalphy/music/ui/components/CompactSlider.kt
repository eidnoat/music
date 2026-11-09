package com.afalphy.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.afalphy.music.ui.theme.AppleMusicRed

@Composable
fun CompactSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    activeColor: Color = AppleMusicRed,
    inactiveColor: Color = Color.Gray.copy(alpha = 0.3f),
    thumbColor: Color = Color.White,
    trackHeight: Dp = 4.dp,
    thumbRadius: Dp = 6.dp
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val currentFraction = if (isDragging) {
        dragFraction
    } else {
        ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp)
            .pointerInput(range) {
                detectTapGestures { offset ->
                    val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val newValue = range.start + fraction * (range.endInclusive - range.start)
                    onValueChange(newValue)
                    onValueChangeFinished?.invoke()
                }
            }
            .pointerInput(range) {
                detectDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val newValue = range.start + dragFraction * (range.endInclusive - range.start)
                        onValueChange(newValue)
                    },
                    onDragEnd = {
                        isDragging = false
                        onValueChangeFinished?.invoke()
                    },
                    onDragCancel = {
                        isDragging = false
                    },
                    onDrag = { change, _ ->
                        dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val newValue = range.start + dragFraction * (range.endInclusive - range.start)
                        onValueChange(newValue)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val trackHeightPx = trackHeight.toPx()
            val thumbRadiusPx = thumbRadius.toPx()
            val y = size.height / 2f
            val startX = thumbRadiusPx
            val endX = size.width - thumbRadiusPx
            val activeX = startX + currentFraction * (endX - startX)

            // Inactive background track
            drawLine(
                color = inactiveColor,
                start = Offset(startX, y),
                end = Offset(endX, y),
                strokeWidth = trackHeightPx,
                cap = StrokeCap.Round
            )

            // Active track
            drawLine(
                color = activeColor,
                start = Offset(startX, y),
                end = Offset(activeX, y),
                strokeWidth = trackHeightPx,
                cap = StrokeCap.Round
            )

            // Thumb
            drawCircle(
                color = Color.Black.copy(alpha = 0.15f),
                radius = thumbRadiusPx + 1.dp.toPx(),
                center = Offset(activeX, y)
            )
            drawCircle(
                color = thumbColor,
                radius = thumbRadiusPx,
                center = Offset(activeX, y)
            )
        }
    }
}
