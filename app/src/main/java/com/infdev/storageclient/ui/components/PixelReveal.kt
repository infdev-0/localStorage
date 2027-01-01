package com.infdev.storageclient.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color

private val blockOrder = FloatArray(64) { i -> ((i * 37 + 11) % 64) / 64f } // fixed shuffle, same for every tile

/**
 * Pixel-block reveal: a grid of squares in the placeholder colour fades away in a scattered order,
 * so a freshly made thumbnail "resolves" instead of popping in. Plays once, only for thumbnails that
 * had to be generated (cache hits show instantly), and the frame value is read in the draw phase only.
 */
@Composable
fun PixelReveal(active: Boolean, color: Color, modifier: Modifier = Modifier, durationMs: Int = 280) {
    if (!active) return
    val progress = remember { Animatable(0f) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMs, easing = LinearEasing))
        done = true
    }
    if (done) return
    Canvas(modifier) {
        val n = 8
        val bw = size.width / n
        val bh = size.height / n
        val p = progress.value
        for (r in 0 until n) for (c in 0 until n) {
            val a = 1f - ((p - blockOrder[r * n + c] * 0.6f) / 0.4f).coerceIn(0f, 1f)
            if (a > 0.01f) drawRect(color.copy(alpha = a), Offset(c * bw, r * bh), Size(bw + 1f, bh + 1f))
        }
    }
}
