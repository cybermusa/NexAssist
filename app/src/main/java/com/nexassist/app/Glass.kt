package com.nexassist.app

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

// The glass look: soft light behind, frosted sheets in front, a bright edge where light catches them.
// The light is already soft, so frosting it needs no live blur. That keeps every phone cool and works from Android 8.

/** The soft light that shows through the glass. */
@Composable
internal fun Backdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val look = LocalLook.current
    Box(
        modifier.fillMaxSize().drawWithCache {
            val base = Brush.verticalGradient(listOf(look.top, look.bottom))
            val r = maxOf(size.width, size.height)
            fun glow(c: Color, a: Float, x: Float, y: Float, k: Float) = Brush.radialGradient(
                0f to c.copy(alpha = a), .5f to c.copy(alpha = a * .4f), 1f to c.copy(alpha = 0f), center = Offset(size.width * x, size.height * y), radius = r * k,
            )
            val glows = listOf(glow(look.glowA, .62f, 1.05f, -.04f, .5f), glow(look.glowB, .6f, 0f, .5f, .42f), glow(look.glowA, .38f, .95f, 1f, .42f))
            onDrawBehind { drawRect(base); glows.forEach { drawRect(it) } }
        },
        content = content,
    )
}

/** A frosted sheet. [tint] colours it, [solid] from 0 to 1 makes it less see-through. */
@Composable
internal fun Modifier.glass(shape: Shape = MaterialTheme.shapes.large, tint: Color = Color.Unspecified, solid: Float = 0f, shadow: Dp = 14.dp): Modifier {
    val look = LocalLook.current
    return drawWithCache {
        val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        val fill = when {
            tint != Color.Unspecified -> Brush.verticalGradient(listOf(tint.copy(alpha = .55f + .45f * solid), tint.copy(alpha = .4f + .6f * solid)))
            solid > 0 -> Brush.verticalGradient(listOf(look.sheetTop.copy(alpha = solid), look.sheetBottom.copy(alpha = solid)))
            else -> Brush.verticalGradient(listOf(Color.White.copy(alpha = .21f), Color.White.copy(alpha = .11f)))
        }
        // Light catches the top edge and fades towards the bottom.
        val edge = Brush.verticalGradient(0f to Color.White.copy(alpha = .62f), .3f to Color.White.copy(alpha = .26f), 1f to Color.White.copy(alpha = .2f))
        val paint = shade(shadow.toPx(), 0x38101218)
        val line = Stroke(1.dp.toPx())
        onDrawBehind {
            // Only outside the sheet, or the shadow would show through it as dirt.
            if (shadow > 0.dp) clipPath(path, ClipOp.Difference) { drawIntoCanvas { it.nativeCanvas.drawPath(path.asAndroidPath(), paint) } }
            drawPath(path, fill)
            drawPath(path, edge, style = line)
        }
    }.clip(shape)
}

/** A solid button face: quiet, even colour with a hint of light from above. */
@Composable
internal fun Modifier.face(from: Color, to: Color, shape: Shape, on: Boolean = true): Modifier = drawWithCache {
    val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
    val fill = Brush.verticalGradient(listOf(from, to))
    val paint = shade(10.dp.toPx(), 0x30101218)
    onDrawBehind {
        if (on) clipPath(path, ClipOp.Difference) { drawIntoCanvas { it.nativeCanvas.drawPath(path.asAndroidPath(), paint) } }
        drawPath(path, fill)
    }
}.clip(shape)

private fun shade(size: Float, color: Int) = Paint().asFrameworkPaint().apply {
    isAntiAlias = true
    this.color = android.graphics.Color.TRANSPARENT
    setShadowLayer(size.coerceAtLeast(.1f), 0f, size * .45f, color)
}

/** What a coloured button looks like. [Color.Unspecified] is the main colour of the look. */
@Composable
internal fun Modifier.paint(color: Color, shape: Shape, on: Boolean = true): Modifier {
    val look = LocalLook.current
    return if (color == Color.Unspecified) face(look.button, look.buttonEnd, shape, on) else face(lerp(color, Color.White, .07f), color, shape, on)
}

@Composable
private fun inkOn(color: Color) = if (color == Color.Unspecified) LocalLook.current.onButton else Color.White

@Composable
private fun Modifier.press(enabled: Boolean, label: String?, onClick: () -> Unit, look: @Composable Modifier.() -> Modifier): Modifier {
    val touches = remember { MutableInteractionSource() }
    val down by touches.collectIsPressedAsState()
    val size by animateFloatAsState(if (down) .96f else 1f, label = "press")
    return scale(size).alpha(if (enabled) 1f else .45f).look()
        .clickable(touches, ripple(), enabled, role = Role.Button, onClick = onClick)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
}

@Composable
internal fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Color.Unspecified, icon: ImageVector? = null, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 54.dp).press(enabled, null, onClick) { paint(color, CircleShape, enabled) }.padding(horizontal = 20.dp, vertical = 12.dp),
    Arrangement.Center, Alignment.CenterVertically,
) {
    val ink = inkOn(color)
    if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = ink); Spacer(Modifier.width(10.dp)) }
    Text(text, color = ink, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
}

@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier, danger: Boolean = false, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 54.dp).press(enabled, null, onClick) { glass(CircleShape, shadow = 8.dp) }.padding(horizontal = 20.dp, vertical = 12.dp),
    Arrangement.Center, Alignment.CenterVertically,
) {
    val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = c); Spacer(Modifier.width(10.dp)) }
    Text(text, color = c, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
}

/** A small round glass button. [color] fills it in. */
@Composable
internal fun RoundButton(icon: ImageVector, label: String, size: Dp = 40.dp, enabled: Boolean = true, color: Color? = null, onClick: () -> Unit) = Box(
    Modifier.size(size).press(enabled, label, onClick) { if (color != null) paint(color, CircleShape, enabled) else glass(CircleShape, shadow = 0.dp) },
    contentAlignment = Alignment.Center,
) { Icon(icon, null, Modifier.size(size * .48f), tint = if (color != null) inkOn(color) else MaterialTheme.colorScheme.onSurface) }

/** Floats over the page. On Android 12 and later the page behind it really is blurred. */
@Composable
internal fun GlassDialog(onDismiss: () -> Unit, wide: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
    val blurs = remember(window) {
        Build.VERSION.SDK_INT >= 31 && window != null && view.context.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled
    }
    SideEffect {
        window ?: return@SideEffect
        window.setDimAmount(if (blurs) .28f else .5f)
        if (blurs && Build.VERSION.SDK_INT >= 31) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = (24 * view.resources.displayMetrics.density).toInt() }
        }
    }
    Column(
        Modifier.padding(horizontal = 22.dp, vertical = 24.dp).widthIn(max = if (wide) 480.dp else 400.dp).fillMaxWidth()
            .glass(RoundedCornerShape(32.dp), solid = if (blurs) .74f else .97f, shadow = 24.dp).padding(24.dp),
        content = content,
    )
}

/** Title, text and two buttons, in the glass style. */
@Composable
internal fun Ask(
    title: String, text: String, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit,
    danger: Boolean = false, dismissible: Boolean = true, top: (@Composable () -> Unit)? = null,
) = GlassDialog({ if (dismissible) onNo() }) {
    Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.CenterHorizontally) {
        if (top != null) { top(); Gap(16) }
        Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Gap(8)
        Text(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    Gap(24)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Quiet(no, Modifier.weight(1f), onClick = onNo)
        Primary(yes, Modifier.weight(1f), color = if (danger) Red else Color.Unspecified, onClick = onYes)
    }
}

internal val Red = Color(0xFFD93A31)
internal val Green = Color(0xFF14804F)

/** The other person's initial on a pale disc. */
@Composable
internal fun Avatar(name: String, icon: ImageVector, size: Dp, ring: Boolean = false) = Box(contentAlignment = Alignment.Center) {
    val look = LocalLook.current
    if (ring) Box(Modifier.size(size * 1.3f).border(1.5.dp, Color.White.copy(alpha = .38f), CircleShape))
    Box(Modifier.size(size).face(look.discTop, look.discBottom, CircleShape), contentAlignment = Alignment.Center) {
        val first = name.trim().firstOrNull()?.uppercase()
        val type = MaterialTheme.typography.headlineMedium
        if (first != null) Text(first, color = look.onDisc, style = type.copy(fontSize = type.fontSize * (size.value / 72)))
        else Icon(icon, null, Modifier.size(size * .48f), tint = look.onDisc)
    }
}
