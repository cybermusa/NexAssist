@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.nexassist.app

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours of the glass look. The app looks the same whether the phone is in light or dark mode. */
internal class Look(
    val top: Color, val bottom: Color, val glowA: Color, val glowB: Color,
    val sheetTop: Color, val sheetBottom: Color,
    val button: Color, val buttonEnd: Color, val onButton: Color,
    val discTop: Color, val discBottom: Color, val onDisc: Color,
    val muted: Color, val accent: Color, val tile: Color,
)

/** Clear glass over light smoke. */
internal val Smoke = Look(
    top = Color(0xFF666D7C), bottom = Color(0xFF393E4A), glowA = Color(0xFFA3ABBC), glowB = Color(0xFF7A8294),
    sheetTop = Color(0xFF5B6271), sheetBottom = Color(0xFF454B58),
    button = Color(0xFFFFFFFF), buttonEnd = Color(0xFFECEEF2), onButton = Color(0xFF16181E),
    discTop = Color(0xFFFFFFFF), discBottom = Color(0xFFD5D9E1), onDisc = Color(0xFF2A2E38),
    muted = Color(0xFFECEEF3), accent = Color.White, tile = Color(0xFF20232B),
)

/** The same glass, warmer, with pearl instead of white. */
internal val Pearl = Look(
    top = Color(0xFF6E6860), bottom = Color(0xFF3E3A34), glowA = Color(0xFFB0A797), glowB = Color(0xFF857D70),
    sheetTop = Color(0xFF625C53), sheetBottom = Color(0xFF4B463F),
    button = Color(0xFFFCF8EF), buttonEnd = Color(0xFFEFE4CD), onButton = Color(0xFF2A2417),
    discTop = Color(0xFFFCF8EF), discBottom = Color(0xFFE6D8BB), onDisc = Color(0xFF3A3222),
    muted = Color(0xFFF1EDE5), accent = Color(0xFFF7EBD0), tile = Color(0xFF25221D),
)

internal val LocalLook = staticCompositionLocalOf { Smoke }

private fun Look.scheme() = darkColorScheme(
    primary = accent, onPrimary = onButton,
    primaryContainer = Color.White.copy(alpha = .22f), onPrimaryContainer = Color.White,
    secondary = Color(0xFF9BEBC2), onSecondary = Color(0xFF00381F),
    secondaryContainer = Color.White.copy(alpha = .2f), onSecondaryContainer = Color.White,
    tertiaryContainer = Color(0xFF6A5732), onTertiaryContainer = Color(0xFFFFEFCB),
    background = bottom, onBackground = Color.White,
    surface = sheetBottom, onSurface = Color.White,
    surfaceVariant = sheetTop, onSurfaceVariant = muted,
    surfaceContainer = sheetBottom, surfaceContainerHigh = sheetTop, surfaceContainerLow = sheetBottom,
    outline = Color.White.copy(alpha = .5f), outlineVariant = Color.White.copy(alpha = .24f),
    error = Color(0xFFFFC9C4), onError = Color(0xFF5A0A06),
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
internal fun NexTheme(look: Look = Smoke, content: @Composable () -> Unit) = CompositionLocalProvider(LocalLook provides look) {
    MaterialTheme(
        colorScheme = remember(look) { look.scheme() },
        typography = Type,
        shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(26.dp)),
    ) { CompositionLocalProvider(LocalContentColor provides Color.White, content = content) }
}
