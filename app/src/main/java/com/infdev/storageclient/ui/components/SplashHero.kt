package com.infdev.storageclient.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Splash hero, drawn entirely in code (no video or image files):
 *
 *   1. dots fly in and assemble the localStorage cloud-and-server logo,
 *   2. the logo breathes for a moment,
 *   3. every dot turns into a 0 or a 1 and the digits drift and flicker,
 *   4. the black screen dissolves away in pixel blocks, revealing the lock screen / setup underneath.
 *
 * Tap anywhere to skip. All animation state is read inside the draw phase, so the frame loop never
 * recomposes anything.
 */
private const val TOTAL_MS = 4200
private const val GATHER_END = 1400f
private const val HOLD_END = 2100f
private const val BINARY_END = 3200f

private fun clamp01(v: Float) = if (v < 0f) 0f else if (v > 1f) 1f else v
private fun easeOutCubic(t: Float): Float { val u = 1f - clamp01(t); return 1f - u * u * u }
private fun smooth(t: Float): Float { val c = clamp01(t); return c * c * (3f - 2f * c) }

@Composable
fun SplashHero(unlocked: Boolean, onFinished: () -> Unit) {
    // Unlocked while the splash is still up: the digits fly into a photo grid and hand over to the app.
    val morph = remember { Animatable(0f) }
    LaunchedEffect(unlocked) {
        if (unlocked) {
            morph.animateTo(1f, tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            onFinished()
        }
    }
    val finish = androidx.compose.runtime.rememberUpdatedState(onFinished)
    val isUnlocked = androidx.compose.runtime.rememberUpdatedState(unlocked)
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(TOTAL_MS, easing = LinearEasing)) }
    LaunchedEffect(Unit) {
        snapshotFlow { progress.value }.first { it >= 1f }
        if (!isUnlocked.value) finish.value()
    }

    val n = LogoDots.PACKED.size
    // Per-dot random values, made once: start scatter (x, y), arrival delay, digit, drift speed.
    val rnd = remember {
        val r = Random(7)
        FloatArray(n * 5) { r.nextFloat() }
    }
    val digits = remember { CharArray(n) { if (it % 3 == 0) '1' else if (it % 2 == 0) '0' else '1' } }
    val blockRnd = remember { FloatArray(4096) { Random(11 + it).nextFloat() } }
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.MONOSPACE
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val word = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { scope.launch { progress.snapTo(1f) } } }
    ) {
        val t = progress.value * TOTAL_MS
        val w = size.width
        val h = size.height

        // ---- logo area ----
        val logoW = min(w * 0.64f, 520.dp.toPx())
        val cell = logoW / 255f
        val left = (w - logoW) / 2f
        val top = h * 0.44f - logoW * LogoDots.ASPECT / 2f

        val m = morph.value
        val morphing = m > 0f
        val gather = if (morphing) 1f else clamp01(t / GATHER_END)
        val binary = if (morphing) 1f else smooth((t - HOLD_END) / (BINARY_END - HOLD_END))
        val dissolve = if (morphing) 0f else clamp01((t - BINARY_END) / (TOTAL_MS - BINARY_END))
        val fly = smooth(m / 0.65f)
        val reveal = clamp01((m - 0.65f) / 0.35f)
        // The Gallery's three columns, below its header.
        val tileW = w / 3f
        val gridTop = 150.dp.toPx()
        val tileRows = kotlin.math.ceil((h - gridTop) / tileW).toInt().coerceAtLeast(1)
        val breath = 1f + 0.05f * sin(t / 260f) * (1f - binary)
        val dotR = cell * 2.0f * breath
        val digitSize = cell * 7.5f
        paint.textSize = digitSize

        // Background: opaque black until the dissolve starts, then square pixel blocks fade out in a
        // random order, revealing the real screen (lock / setup) that is already composed underneath.
        if (dissolve <= 0f) {
            drawRect(Color.Black.copy(alpha = 1f - reveal))
        } else {
            val bs = 28.dp.toPx()
            val cols = kotlin.math.ceil(w / bs).toInt()
            val rows = kotlin.math.ceil(h / bs).toInt()
            for (row in 0 until rows) for (col in 0 until cols) {
                val k = blockRnd[(row * cols + col) % blockRnd.size]
                val a = 1f - clamp01((dissolve - k * 0.7f) / 0.3f)
                if (a > 0.01f) drawRect(Color.Black.copy(alpha = a), Offset(col * bs, row * bs), Size(bs + 1f, bs + 1f))
            }
        }

        if (morphing) {
            val side = (tileW - 3.dp.toPx()) * smooth((m - 0.25f) / 0.45f)
            val shade = Color(0xFF1C1C1C).copy(alpha = 1f - reveal)
            for (k in 0 until tileRows * 3) {
                val cx = (k % 3 + 0.5f) * tileW
                val cy = gridTop + (k / 3 + 0.5f) * tileW
                drawRoundRect(shade, Offset(cx - side / 2, cy - side / 2), Size(side, side), androidx.compose.ui.geometry.CornerRadius(11.dp.toPx()))
            }
        }

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            val flicker = floor(t / 120f).toInt()
            for (i in 0 until n) {
                val p = LogoDots.PACKED[i]
                val tx = left + (p shr 8) * cell
                val ty = top + (p and 0xFF) * cell
                val r0 = rnd[i * 5]; val r1 = rnd[i * 5 + 1]; val delay = rnd[i * 5 + 2] * 0.45f
                val sx = w * (r0 * 1.4f - 0.2f)
                val sy = h * (r1 * 1.2f - 0.1f)
                val e = easeOutCubic((gather - delay) / (1f - delay))
                var x = sx + (tx - sx) * e
                var y = sy + (ty - sy) * e
                val drift = rnd[i * 5 + 3]
                y += binary * drift * 46.dp.toPx() + dissolve * dissolve * (60f + drift * 140f).dp.toPx()
                x += binary * (rnd[i * 5 + 4] - 0.5f) * 10.dp.toPx()

                if (morphing) {
                    val k = i % (tileRows * 3)
                    val gx = (k % 3 + 0.5f) * tileW + (rnd[i * 5] - 0.5f) * tileW * 0.8f
                    val gy = gridTop + (k / 3 + 0.5f) * tileW + (rnd[i * 5 + 1] - 0.5f) * tileW * 0.8f
                    x += (gx - x) * fly
                    y += (gy - y) * fly
                }
                val appear = clamp01(e * 3f)
                val dotAlpha = appear * (1f - binary)
                if (dotAlpha > 0.01f) {
                    paint.alpha = (dotAlpha * 255).toInt()
                    nc.drawCircle(x, y, dotR, paint)
                }
                val digitAlpha = binary * (1f - dissolve) * (1f - smooth((m - 0.4f) / 0.4f))
                if (digitAlpha > 0.01f) {
                    val flip = ((flicker + i * 7) % 6 == 0)
                    val ch = if (flip) (if (digits[i] == '0') '1' else '0') else digits[i]
                    paint.alpha = (digitAlpha * 255).toInt()
                    nc.drawText(charArrayOf(ch), 0, 1, x, y + digitSize * 0.35f, paint)
                }
            }
            // wordmark during the hold
            val wa = if (morphing) 0f else smooth((t - 1100f) / 500f) * (1f - smooth((t - HOLD_END) / 500f))
            if (wa > 0.01f) {
                word.textSize = 26.dp.toPx()
                word.alpha = (wa * 255).toInt()
                nc.drawText("localStorage", w / 2f, top + logoW * LogoDots.ASPECT + 56.dp.toPx(), word)
            }
        }
    }
}
