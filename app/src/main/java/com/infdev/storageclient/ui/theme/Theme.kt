package com.infdev.storageclient.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Pure, deliberate black-and-white palette - no accent color. Selection/active
// states are communicated through weight and contrast, not color.
private val Black = Color(0xFF000000)
private val White = Color(0xFFFFFFFF)
private val Charcoal = Color(0xFF1A1A1A)
private val LightGray = Color(0xFFF2F2F2)
private val MidGray = Color(0xFF9E9E9E)
private val Divider = Color(0xFFE0E0E0)

private val DarkScheme = darkColorScheme(
    primary = White,
    onPrimary = Black,
    secondary = MidGray,
    onSecondary = Black,
    background = Black,
    onBackground = White,
    surface = Black,
    onSurface = White,
    surfaceVariant = Charcoal,
    onSurfaceVariant = LightGray,
    outline = Color(0xFF2A2A2A),
    surfaceTint = Black,      // no tonal tinting of sheets, menus or bars
    error = White             // even errors stay monochrome; conveyed via text, not red
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, letterSpacing = 0.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 18.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.5.sp)
)

/** Always AMOLED black, whatever the system theme is. */
@Composable
fun StorageClientTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, typography = AppTypography, content = content)
}
