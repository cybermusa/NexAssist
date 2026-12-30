package com.nexassist.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Near-black, outlined cards and one neon lime accent. The same whether the phone is in light or dark mode.
internal val Lime = Color(0xFFC6FF00)
internal val Ink = Color(0xFF12140A) // on lime
internal val Night = Color(0xFF0F0F0F)
internal val Card = Color(0xFF1B1B1B)
internal val Raised = Color(0xFF2A2A27)
internal val Line = Color(0xFF3A3A32)
internal val Paper = Color(0xFFF5F5EF)
internal val Dim = Color(0xFFABABA1)
internal val Red = Color(0xFFD93A31)

private val Scheme = darkColorScheme(
    primary = Lime, onPrimary = Ink, primaryContainer = Lime, onPrimaryContainer = Ink,
    secondary = Lime, onSecondary = Ink, secondaryContainer = Raised, onSecondaryContainer = Paper,
    tertiary = Lime, onTertiary = Ink, tertiaryContainer = Raised, onTertiaryContainer = Paper,
    background = Night, onBackground = Paper, surface = Night, onSurface = Paper,
    surfaceVariant = Raised, onSurfaceVariant = Dim,
    surfaceContainerLowest = Night, surfaceContainerLow = Card, surfaceContainer = Card, surfaceContainerHigh = Card, surfaceContainerHighest = Raised,
    outline = Color(0xFF6B6B60), outlineVariant = Line,
    error = Color(0xFFFF8A80), onError = Color(0xFF3B0703),
)

private fun style(size: Int, line: Int, w: FontWeight, tracking: Double = 0.0) = TextStyle(fontWeight = w, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp)

private val Type = Typography(
    displaySmall = style(44, 52, FontWeight.Bold, 1.5),
    headlineMedium = style(28, 36, FontWeight.SemiBold, -0.3),
    titleLarge = style(20, 28, FontWeight.SemiBold),
    titleMedium = style(16, 24, FontWeight.Medium, 0.2),
    bodyLarge = style(16, 24, FontWeight.Normal, 0.4),
    bodyMedium = style(14, 20, FontWeight.Normal, 0.25),
    bodySmall = style(13, 18, FontWeight.Normal, 0.25),
    labelLarge = style(15, 20, FontWeight.SemiBold, 0.1),
    labelMedium = style(12, 16, FontWeight.Medium, 0.3),
)

@Composable
internal fun NexTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = Scheme, typography = Type,
    shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(26.dp)),
) { CompositionLocalProvider(LocalContentColor provides Paper, content = content) }
