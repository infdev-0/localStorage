package com.infdev.storageclient.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * One shared rotation angle (degrees) for every sync glyph on screen. The value is only
 * ever read inside graphicsLayer {}, so spinning costs zero recompositions - just a layer
 * update per frame - and the animation clock is only created when [active] (nothing pending
 * means no animation ticking at all).
 */
@Composable
fun rememberSyncRotation(active: Boolean): State<Float> {
    if (!active) return remember { mutableStateOf(0f) }
    val transition = rememberInfiniteTransition(label = "sync-arrows")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "sync-arrows-angle"
    )
}

/**
 * Two small circular arrows chasing each other (the "yet to sync" indicator).
 * Drawn on a Canvas, so it adds no icon assets and scales/tints cleanly.
 */
@Composable
fun SyncArrows(
    rotation: State<Float>,
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    color: Color = Color.White,
    strokeWidth: Dp = 1.5.dp
) {
    Canvas(
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotation.value }
    ) {
        val sw = strokeWidth.toPx()
        val head = sw * 1.7f
        val inset = sw / 2f + head * 0.55f
        val d = this.size.minDimension - inset * 2f
        val topLeft = Offset(inset, inset)
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val r = d / 2f
        val sweep = 140f
        for (start in floatArrayOf(205f, 25f)) {
            drawArc(
                color = color,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = Size(d, d),
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
            // Arrow head at the leading end of the arc (clockwise direction of travel).
            val end = Math.toRadians((start + sweep).toDouble())
            val tip = Offset(center.x + r * cos(end).toFloat(), center.y + r * sin(end).toFloat())
            val tangent = Offset(-sin(end).toFloat(), cos(end).toFloat())
            val normal = Offset(cos(end).toFloat(), sin(end).toFloat())
            val ahead = Offset(tip.x + tangent.x * head * 0.4f, tip.y + tangent.y * head * 0.4f)
            for (side in floatArrayOf(1f, -1f)) {
                val back = Offset(
                    tip.x - tangent.x * head * 0.35f + normal.x * head * 0.7f * side,
                    tip.y - tangent.y * head * 0.35f + normal.y * head * 0.7f * side
                )
                drawLine(color, ahead, back, strokeWidth = sw, cap = StrokeCap.Round)
            }
        }
    }
}
