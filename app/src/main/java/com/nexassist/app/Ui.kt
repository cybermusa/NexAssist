package com.nexassist.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

// Flat colours and thin outlines: nothing to blur or shade, so it stays cool and quick on every phone.

@Composable
internal fun Backdrop(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize().background(Night), content = content)

/** A dark card with a thin outline. */
internal fun Modifier.card(shape: Shape = RoundedCornerShape(26.dp), color: Color = Card, line: Color = Line) =
    clip(shape).background(color).border(1.dp, line, shape)

internal fun inkOn(color: Color) = if (color == Lime) Ink else Color.White

@Composable
private fun Modifier.press(enabled: Boolean, label: String?, onClick: () -> Unit, look: Modifier.() -> Modifier): Modifier {
    val touches = remember { MutableInteractionSource() }
    val down by touches.collectIsPressedAsState()
    val size by animateFloatAsState(if (down) .96f else 1f, label = "press")
    return scale(size).alpha(if (enabled) 1f else .4f).look()
        .clickable(touches, ripple(), enabled, role = Role.Button, onClick = onClick)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
}

@Composable
private fun Pill(text: String, ink: Color, modifier: Modifier, enabled: Boolean, icon: ImageVector?, onClick: () -> Unit, look: Modifier.() -> Modifier) = Row(
    modifier.fillMaxWidth().heightIn(min = 54.dp).press(enabled, null, onClick, look).padding(horizontal = 20.dp, vertical = 12.dp),
    Arrangement.Center, Alignment.CenterVertically,
) {
    if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = ink); Spacer(Modifier.width(10.dp)) }
    Text(text, color = ink, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
}

@Composable
internal fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Lime, icon: ImageVector? = null, onClick: () -> Unit) =
    Pill(text, inkOn(color), modifier, enabled, icon, onClick) { clip(CircleShape).background(color) }

@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier, danger: Boolean = false, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    Pill(text, if (danger) MaterialTheme.colorScheme.error else Paper, modifier, enabled, icon, onClick) { card(CircleShape) }

/** A small round button. [color] fills it in. */
@Composable
internal fun RoundButton(icon: ImageVector, label: String, size: Dp = 40.dp, enabled: Boolean = true, color: Color? = null, onClick: () -> Unit) = Box(
    Modifier.size(size).press(enabled, label, onClick) { if (color != null) clip(CircleShape).background(color) else card(CircleShape) },
    contentAlignment = Alignment.Center,
) { Icon(icon, null, Modifier.size(size * .48f), tint = if (color != null) inkOn(color) else Paper) }

/** Floats over the page. */
@Composable
internal fun Popup(onDismiss: () -> Unit, wide: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setDimAmount(.72f) }
    Column(
        Modifier.padding(horizontal = 22.dp, vertical = 24.dp).widthIn(max = if (wide) 480.dp else 400.dp).fillMaxWidth().card(RoundedCornerShape(30.dp)).padding(24.dp),
        content = content,
    )
}

/** Title, text and two buttons. */
@Composable
internal fun Ask(
    title: String, text: String, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit,
    danger: Boolean = false, dismissible: Boolean = true, top: (@Composable () -> Unit)? = null,
) = Popup({ if (dismissible) onNo() }) {
    Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.CenterHorizontally) {
        if (top != null) { top(); Gap(16) }
        Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, color = Paper, textAlign = TextAlign.Center)
        Gap(8)
        Text(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = Dim, textAlign = TextAlign.Center)
    }
    Gap(24)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Quiet(no, Modifier.weight(1f), onClick = onNo)
        Primary(yes, Modifier.weight(1f), color = if (danger) Red else Lime, onClick = onYes)
    }
}

/** The other person's initial on a lime disc. */
@Composable
internal fun Avatar(name: String, icon: ImageVector, size: Dp, ring: Boolean = false) = Box(contentAlignment = Alignment.Center) {
    if (ring) Box(Modifier.size(size * 1.3f).border(1.5.dp, Lime.copy(alpha = .4f), CircleShape))
    Box(Modifier.size(size).clip(CircleShape).background(Lime), contentAlignment = Alignment.Center) {
        val first = name.trim().firstOrNull()?.uppercase()
        val type = MaterialTheme.typography.headlineMedium
        if (first != null) Text(first, color = Ink, style = type.copy(fontSize = type.fontSize * (size.value / 72)))
        else Icon(icon, null, Modifier.size(size * .48f), tint = Ink)
    }
}

/** A heading and an outlined card of rows, with a thin line between them. */
@Composable
internal fun Section(title: String, vararg rows: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Gap(12)
    Column(Modifier.fillMaxWidth().card()) {
        rows.forEachIndexed { i, row ->
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = Line)
            row()
        }
    }
}

/** One line of a [Section]: what it is on the left, how it is set on the right. */
@Composable
internal fun Setting(icon: ImageVector, title: String, value: String, about: String? = null, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).heightIn(min = 68.dp).padding(horizontal = 20.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(22.dp), tint = Dim)
    Column(Modifier.weight(1f).padding(horizontal = 18.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize * .9f))
        if (about != null) Text(about, style = MaterialTheme.typography.bodyMedium, color = Dim)
    }
    Text(value, Modifier.widthIn(max = 130.dp), style = MaterialTheme.typography.bodyMedium, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

internal class Tab(val icon: ImageVector, val name: String)

/** The floating bar at the bottom. The page you are on has a lime pill. */
@Composable
internal fun FloatingBar(tabs: List<Tab>, now: Int, go: (Int) -> Unit) = Row(
    Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 10.dp).card(CircleShape).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.SpaceEvenly,
) {
    tabs.forEachIndexed { i, t ->
        val on = i == now
        Column(
            Modifier.weight(1f).clip(CircleShape).selectable(on, role = Role.Tab) { go(i) }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(58.dp, 34.dp).clip(CircleShape).background(if (on) Lime else Color.Transparent), contentAlignment = Alignment.Center) {
                Icon(t.icon, null, Modifier.size(22.dp), tint = if (on) Ink else Dim)
            }
            Gap(4)
            Text(t.name, style = MaterialTheme.typography.labelMedium, color = if (on) Paper else Dim)
        }
    }
}
