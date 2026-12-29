package com.nexassist.app

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            NexTheme(dark = true) {
                val s by Viewer.state.collectAsStateWithLifecycle()
                LaunchedEffect(s.phase) { if (s.phase == ViewerPhase.Idle) finish() }
                Session(s)
            }
        }
    }

    override fun onStart() { super.onStart(); Viewer.pause(false) }
    override fun onStop() { if (!isChangingConfigurations) Viewer.pause(true); super.onStop() }
}

@Composable
private fun Session(s: ViewerState) {
    val track by Viewer.video.collectAsStateWithLifecycle()
    var aspect by remember { mutableFloatStateOf(0f) }
    var typing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    BackHandler { if (typing) typing = false else leaving = true }

    Column(Modifier.fillMaxSize().background(Color(0xFF05080F)).safeDrawingPadding()) {
        TopBar(s) { leaving = true }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            track?.let { t ->
                key(t) { RemoteScreen(t, if (aspect > 0) Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1) else Modifier.fillMaxSize()) { aspect = it } }
            }
            if (!s.linkUp || s.phase != ViewerPhase.Live || aspect == 0f) Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(if (s.linkUp) "Opening their screen" else if (aspect == 0f) "Connecting" else "Reconnecting", Modifier.padding(start = 14.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if (!s.canControl) Text(
            "View only. Ask them to turn on remote control in NexAssist.",
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        if (typing) TypeBar { typing = false } else Controls(s) { typing = true }
    }

    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("End this session?", style = MaterialTheme.typography.titleLarge) },
        text = { Text("You'll need a new code to connect again.", style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { TextButton({ leaving = false; Viewer.end(null) }) { Text("End session", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ leaving = false }) { Text("Stay") } },
    )
}

@Composable
private fun TopBar(s: ViewerState, end: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    val rtt = s.stats?.rttMs ?: 0
    val color = when { !s.linkUp || s.stats == null -> Color(0xFF8391A8); rtt < 150 -> Color(0xFF3DD68C); rtt < 350 -> Color(0xFFFFC53D); else -> Color(0xFFFF8088) }
    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
    Text(
        if (!s.linkUp || s.stats == null) "Connecting" else "$rtt ms, ${if (s.stats.relayed) "relay" else "direct"}",
        Modifier.padding(start = 10.dp).weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    var menu by remember { mutableStateOf(false) }
    Box {
        TextButton({ menu = true }) { Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp)); Text(s.quality.name, Modifier.padding(start = 8.dp)) }
        DropdownMenu(menu, { menu = false }) {
            listOf(Quality.Smooth to "Best for slow internet", Quality.Balanced to "Recommended", Quality.Sharp to "Clearest text, uses more data").forEach { (q, hint) ->
                DropdownMenuItem(
                    text = { Column { Text(q.name, style = MaterialTheme.typography.labelLarge); Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                    trailingIcon = { if (q == s.quality) Icon(Icons.Rounded.Check, "Selected") },
                    onClick = { Viewer.quality(q); menu = false },
                )
            }
        }
    }
    TextButton(end) { Text("End", color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun Controls(s: ViewerState, type: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), Arrangement.SpaceEvenly) {
    val on = s.canControl && s.linkUp
    Ctl(Icons.AutoMirrored.Rounded.ArrowBack, "Back", on) { Viewer.key("back") }
    Ctl(Icons.Rounded.RadioButtonUnchecked, "Home", on) { Viewer.key("home") }
    Ctl(Icons.Rounded.CropSquare, "Recents", on) { Viewer.key("recents") }
    Ctl(Icons.Rounded.Keyboard, "Type", on, type)
    Ctl(Icons.Rounded.Notifications, "Alerts", on) { Viewer.key("notifications") }
    Ctl(Icons.Rounded.Settings, "Panel", on) { Viewer.key("quick") }
}

@Composable
private fun RowScope.Ctl(icon: ImageVector, label: String, on: Boolean, click: () -> Unit) =
    TextButton(click, Modifier.weight(1f), on, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), contentPadding = PaddingValues(vertical = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }

@Composable
private fun TypeBar(close: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val send = { if (text.isNotEmpty()) { Viewer.text(text); text = "" } }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f).focusRequester(focus), placeholder = { Text("Type here, then send") },
                shape = MaterialTheme.shapes.medium, maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            )
            IconButton(send, enabled = text.isNotEmpty()) { Icon(Icons.AutoMirrored.Rounded.Send, "Send text") }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            TextButton({ Viewer.edit("backspace") }) { Icon(Icons.AutoMirrored.Rounded.Backspace, null, Modifier.size(18.dp)); Text("Delete", Modifier.padding(start = 8.dp)) }
            TextButton({ Viewer.edit("enter") }) { Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, null, Modifier.size(18.dp)); Text("Enter", Modifier.padding(start = 8.dp)) }
            TextButton(close) { Text("Done") }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun RemoteScreen(track: VideoTrack, modifier: Modifier, onAspect: (Float) -> Unit) {
    AndroidView(
        modifier = modifier,
        factory = { c ->
            SurfaceViewRenderer(c).apply {
                init(Rtc.egl.eglBaseContext, object : RendererCommon.RendererEvents {
                    override fun onFirstFrameRendered() {}
                    override fun onFrameResolutionChanged(w: Int, h: Int, rotation: Int) {
                        val a = if (rotation % 180 == 0) w.toFloat() / h else h.toFloat() / w
                        onMain { onAspect(a) }
                    }
                })
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                track.addSink(this)
                var sentAt = 0L
                setOnTouchListener { v, e ->
                    val x = (e.x / v.width).coerceIn(0f, 1f)
                    val y = (e.y / v.height).coerceIn(0f, 1f)
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { sentAt = e.eventTime; Viewer.touch("d", x, y) }
                        // 60 points a second is enough to feel live without flooding a weak network.
                        MotionEvent.ACTION_MOVE -> if (e.eventTime - sentAt >= 16) { sentAt = e.eventTime; Viewer.touch("m", x, y) }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Viewer.touch("u", x, y)
                    }
                    true
                }
            }
        },
        onRelease = { v -> runCatching { track.removeSink(v) }; v.release() },
    )
}
