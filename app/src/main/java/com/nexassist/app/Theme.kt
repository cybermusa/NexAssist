@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.nexassist.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF2453F0), onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E9FF), onPrimaryContainer = Color(0xFF12307F),
    secondary = Color(0xFF0B7F6D), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5F5EE), onSecondaryContainer = Color(0xFF07493F),
    tertiaryContainer = Color(0xFFFFEFD2), onTertiaryContainer = Color(0xFF6B4200),
    background = Color(0xFFF4F6FA), onBackground = Color(0xFF101828),
    surface = Color.White, onSurface = Color(0xFF101828),
    surfaceVariant = Color(0xFFEAEEF5), onSurfaceVariant = Color(0xFF505D73),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerLow = Color.White,
    outline = Color(0xFFC3CBD9), outlineVariant = Color(0xFFE0E5EE),
    error = Color(0xFFC9303A), onError = Color.White,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7D9BFF), onPrimary = Color(0xFF08184A),
    primaryContainer = Color(0xFF1D2F66), onPrimaryContainer = Color(0xFFDCE4FF),
    secondary = Color(0xFF5EEAD4), onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF0E3B36), onSecondaryContainer = Color(0xFFB9F6EA),
    tertiaryContainer = Color(0xFF40300F), onTertiaryContainer = Color(0xFFFFDFA6),
    background = Color(0xFF0A101C), onBackground = Color(0xFFEDF1F8),
    surface = Color(0xFF131C2E), onSurface = Color(0xFFEDF1F8),
    surfaceVariant = Color(0xFF1C2739), onSurfaceVariant = Color(0xFFA3B0C6),
    surfaceContainer = Color(0xFF131C2E), surfaceContainerHigh = Color(0xFF182337), surfaceContainerLow = Color(0xFF131C2E),
    outline = Color(0xFF3A4860), outlineVariant = Color(0xFF243046),
    error = Color(0xFFFF8088), onError = Color(0xFF4A050B),
)

private fun manrope(w: FontWeight) = Font(R.font.manrope, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
val Manrope = FontFamily(manrope(FontWeight.Medium), manrope(FontWeight.SemiBold), manrope(FontWeight.Bold), manrope(FontWeight.ExtraBold))

private fun style(size: Int, line: Int, w: FontWeight, tracking: Double = 0.0) =
    TextStyle(fontFamily = Manrope, fontWeight = w, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp)

private val Type = Typography(
    displaySmall = style(44, 52, FontWeight.ExtraBold, 1.0),
    headlineMedium = style(28, 36, FontWeight.ExtraBold, -0.4),
    titleLarge = style(20, 28, FontWeight.Bold, -0.2),
    titleMedium = style(16, 24, FontWeight.Bold),
    bodyLarge = style(16, 24, FontWeight.Medium),
    bodyMedium = style(14, 21, FontWeight.Medium),
    bodySmall = style(13, 19, FontWeight.Medium),
    labelLarge = style(15, 20, FontWeight.Bold),
    labelMedium = style(12, 16, FontWeight.SemiBold),
)

@Composable
fun NexTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (dark) Dark else Light,
    typography = Type,
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)),
    content = content,
)
