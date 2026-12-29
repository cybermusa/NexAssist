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
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.roundToInt

class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Hiding this phone's navigation bar gives the picture more room and keeps its gestures out of the way.
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
        // Some phones slow their screen down for video. The fastest rate shows each picture sooner.
        ContextCompat.getDisplayOrDefault(this).let { d ->
            val now = d.mode
            val best = d.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }.maxByOrNull { it.refreshRate }
            window.attributes = window.attributes.apply { preferredDisplayModeId = (best ?: now).modeId }
        }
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
    SessionLayout(s, aspect) { m -> track?.let { t -> key(t) { RemoteScreen(t, m) { aspect = it } } } }
}

/** The other phone's picture gets the whole screen. Everything else floats on top or stays hidden. */
@Composable
internal fun SessionLayout(s: ViewerState, aspect: Float, picture: @Composable (Modifier) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    BackHandler { if (typing) typing = false else if (open) open = false else leaving = true }

    Column(Modifier.fillMaxSize().background(Color(0xFF05080F)).safeDrawingPadding()) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val tall = aspect < maxWidth / maxHeight
                picture(if (aspect > 0) Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = tall) else Modifier.fillMaxSize())
            }
            if (!s.linkUp || s.phase != ViewerPhase.Live || aspect == 0f) Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(if (s.linkUp) "Opening their screen" else if (aspect == 0f) "Connecting" else "Reconnecting", Modifier.padding(start = 14.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (!s.canControl) Text(
                "View only. Ask them to turn on remote control in NexAssist.",
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            if (!typing) Floating { drag ->
                if (open) Tools(s, drag, close = { open = false }, type = { open = false; typing = true }, end = { leaving = true })
                else Handle(s, drag) { open = true }
            }
        }
        if (typing) TypeBar { typing = false }
    }

    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("End this session?", style = MaterialTheme.typography.titleLarge) },
        text = { Text("You'll need a new code to connect again.", style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { TextButton({ leaving = false; Viewer.end(null) }) { Text("End session", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ leaving = false }) { Text("Stay") } },
    )
}

/** Holds something that can be dragged anywhere, and keeps it on screen when it or the screen changes size. */
@Composable
private fun Floating(content: @Composable (drag: Modifier) -> Unit) {
    var x by rememberSaveable { mutableFloatStateOf(1f) }
    var y by rememberSaveable { mutableFloatStateOf(0.6f) }
    var room by remember { mutableStateOf(IntSize.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val drag = Modifier.pointerInput(Unit) {
        detectDragGestures { e, by ->
            e.consume()
            val w = room.width - size.width
            val h = room.height - size.height
            if (w > 0) x = (x + by.x / w).coerceIn(0f, 1f)
            if (h > 0) y = (y + by.y / h).coerceIn(0f, 1f)
        }
    }
    Box(Modifier.fillMaxSize().onSizeChanged { room = it }) {
        Box(
            Modifier
                .offset { IntOffset((x * (room.width - size.width).coerceAtLeast(0)).roundToInt(), (y * (room.height - size.height).coerceAtLeast(0)).roundToInt()) }
                .onSizeChanged { size = it }
        ) { content(drag) }
    }
}

@Composable
private fun linkColor(s: ViewerState): Color {
    val rtt = s.stats?.rttMs ?: 0
    return when { !s.linkUp || s.stats == null -> Color(0xFF8391A8); rtt < 150 -> Color(0xFF3DD68C); rtt < 350 -> Color(0xFFFFC53D); else -> Color(0xFFFF8088) }
}

@Composable
private fun Handle(s: ViewerState, drag: Modifier, open: () -> Unit) = Box(Modifier.padding(4.dp).then(drag)) {
    Surface(open, Modifier.size(48.dp), shape = CircleShape, color = Color(0xB3131C2E), contentColor = Color.White) {
        Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Apps, "Controls", Modifier.size(24.dp)) }
    }
    Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(10.dp).clip(CircleShape).background(linkColor(s)))
}

@Composable
private fun Tools(s: ViewerState, drag: Modifier, close: () -> Unit, type: () -> Unit, end: () -> Unit) = Surface(
    Modifier.padding(4.dp).width(248.dp), shape = MaterialTheme.shapes.large, color = Color(0xF0131C2E), contentColor = Color.White,
) {
    val on = s.canControl && s.linkUp
    // Back is often tapped several times in a row. The others show something new, so the panel gets out of the way.
    fun key(k: String) { Viewer.key(k); if (k != "back") close() }
    Column(Modifier.padding(bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth().then(drag).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(linkColor(s)))
            Text(
                if (!s.linkUp || s.stats == null) "Connecting" else "${s.stats.rttMs} ms, ${if (s.stats.relayed) "relay" else "direct"}, ${s.stats.fps} fps",
                Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.labelMedium, color = Color(0xFFB4C0D6), maxLines = 1,
            )
            IconButton(close) { Icon(Icons.Rounded.Close, "Hide controls", Modifier.size(20.dp)) }
        }
        Row {
            Ctl(Icons.AutoMirrored.Rounded.ArrowBack, "Back", on) { key("back") }
            Ctl(Icons.Rounded.RadioButtonUnchecked, "Home", on) { key("home") }
            Ctl(Icons.Rounded.CropSquare, "Recents", on) { key("recents") }
        }
        Row {
            Ctl(Icons.Rounded.Keyboard, "Type", on, type)
            Ctl(Icons.Rounded.Notifications, "Alerts", on) { key("notifications") }
            Ctl(Icons.Rounded.Settings, "Panel", on) { key("quick") }
        }
        TextButton(end, Modifier.fillMaxWidth()) { Text("End session", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun RowScope.Ctl(icon: ImageVector, label: String, on: Boolean, click: () -> Unit) =
    TextButton(click, Modifier.weight(1f), on, colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color(0xFF66728A)), contentPadding = PaddingValues(vertical = 8.dp)) {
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
                setEnableHardwareScaler(false) // draw at full screen resolution, so text stays crisp
                track.addSink(this)
                var sentAt = 0L
                setOnTouchListener { v, e ->
                    val x = (e.x / v.width).coerceIn(0f, 1f)
                    val y = (e.y / v.height).coerceIn(0f, 1f)
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { sentAt = e.eventTime; Viewer.touch("d", x, y) }
                        // 60 to 90 points a second, depending on the screen, feels live without flooding a weak network.
                        MotionEvent.ACTION_MOVE -> if (e.eventTime - sentAt >= 10) { sentAt = e.eventTime; Viewer.touch("m", x, y) }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Viewer.touch("u", x, y)
                    }
                    true
                }
            }
        },
        onRelease = { v -> runCatching { track.removeSink(v) }; v.release() },
    )
}
