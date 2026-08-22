package com.infdev.storageclient.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * A small drawn mark evoking a terminal/localhost prompt (a bracket + cursor
 * dot) rendered purely in the current theme's foreground color - no bitmap
 * asset needed, so it's crisp at any size and always matches light/dark mode.
 */
@Composable
fun LocalhostLogo(modifier: Modifier = Modifier) {
    val strokeColor = MaterialTheme.colorScheme.onBackground

    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val stroke = Stroke(width = size.width * 0.14f, cap = StrokeCap.Round)
            // Angle bracket ">" shape
            val midY = size.height / 2f
            drawLine(
                color = strokeColor,
                start = Offset(size.width * 0.22f, size.height * 0.24f),
                end = Offset(size.width * 0.58f, midY),
                strokeWidth = stroke.width,
                cap = StrokeCap.Round
            )
            drawLine(
                color = strokeColor,
                start = Offset(size.width * 0.58f, midY),
                end = Offset(size.width * 0.22f, size.height * 0.76f),
                strokeWidth = stroke.width,
                cap = StrokeCap.Round
            )
            // Cursor underscore
            drawLine(
                color = strokeColor,
                start = Offset(size.width * 0.68f, size.height * 0.76f),
                end = Offset(size.width * 0.88f, size.height * 0.76f),
                strokeWidth = stroke.width,
                cap = StrokeCap.Round
            )
        }
        Text(
            text = "localhost",
            style = MaterialTheme.typography.titleLarge,
            color = strokeColor,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}
