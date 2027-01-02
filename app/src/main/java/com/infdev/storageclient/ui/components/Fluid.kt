package com.infdev.storageclient.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/** A switch with some weight: the thumb stretches while pressed and settles with a spring. */
@Composable
fun FluidSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val position by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.72f, stiffness = 320f), label = "thumb")
    val stretch by animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = 500f), label = "stretch")

    Canvas(
        modifier
            .size(width = 58.dp, height = 34.dp)
            .toggleable(value = checked, interactionSource = source, indication = null, role = Role.Switch) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCheckedChange(it)
            }
    ) {
        val p = position.coerceIn(0f, 1f)
        drawRoundRect(lerp(Color(0xFF242424), Color.White, p), cornerRadius = CornerRadius(size.height / 2))
        val pad = 4.dp.toPx()
        val d = size.height - 2 * pad
        val w = d + 8.dp.toPx() * stretch
        val x = pad + (size.width - 2 * pad - w) * p
        drawRoundRect(
            color = lerp(Color(0xFFBDBDBD), Color.Black, p),
            topLeft = Offset(x, pad),
            size = Size(w, d),
            cornerRadius = CornerRadius(d / 2)
        )
    }
}

/**
 * White save button. Pressing it runs a short burst of binary, then says whether something was
 * saved or there was nothing to save. [onSave] returns true when it changed anything.
 */
@Composable
fun BinarySaveButton(modifier: Modifier = Modifier, onSave: () -> Boolean) {
    var label by remember { mutableStateOf("Save") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .pressScale(source)
            .clip(RoundedCornerShape(50))
            .background(Color.White)
            .clickable(interactionSource = source, indication = null, enabled = !busy) {
                busy = true
                val changed = onSave()
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                scope.launch {
                    repeat(if (changed) 9 else 5) {
                        label = String(CharArray(8) { if (Random.nextBoolean()) '1' else '0' })
                        delay(55)
                    }
                    label = if (changed) "Saved ✓" else "Nothing to save"
                    delay(1400)
                    label = "Save"
                    busy = false
                }
            }
            .defaultMinSize(minWidth = 128.dp)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        val binary = label.isNotEmpty() && (label[0] == '0' || label[0] == '1')
        if (binary) {
            Text(label, color = Color.Black, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
        } else {
            AnimatedContent(label, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(90)) }, label = "save") {
                Text(it, color = Color.Black, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
