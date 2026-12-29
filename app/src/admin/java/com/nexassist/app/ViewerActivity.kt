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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Session(s: ViewerState) {
    val track by Viewer.video.collectAsStateWithLifecycle()
    var aspect by remember { mutableFloatStateOf(0f) }
    var typing by remember { mutableStateOf(false) }
    var showApps by remember { mutableStateOf(false) }
    var showUi by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    BackHandler {
        when {
            showApps -> showApps = false
            showUi -> showUi = false
            typing -> typing = false
            else -> leaving = true
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF05080F)).safeDrawingPadding()) {
        TopBar(s, onToggleVideo = { Viewer.pause(!s.videoPaused) }, end = { leaving = true })
        s.notice?.let { msg ->
            LaunchedEffect(msg) {
                kotlinx.coroutines.delay(2500)
                Viewer.clearNotice()
            }
            Text(
                msg,
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            track?.let { t ->
                key(t) { RemoteScreen(t, if (aspect > 0) Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1) else Modifier.fillMaxSize()) { aspect = it } }
            }
            if (!s.linkUp || s.phase != ViewerPhase.Live || aspect == 0f) Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(if (s.linkUp) "Opening their screen" else if (aspect == 0f) "Connecting" else "Reconnecting", Modifier.padding(start = 14.dp), style = MaterialTheme.typography.bodyLarge)
                }
            } else if (s.videoPaused) Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PauseCircle, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Video paused", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
                    TextButton({ Viewer.pause(false) }) { Text("Resume") }
                }
            }
        }
        if (!s.canControl) Text(
            "View only. Ask them to turn on remote control in NexAssist.",
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        if (typing) {
            TypeBar { typing = false }
        } else {
            Controls(
                s = s,
                type = { typing = true },
                apps = { showApps = true; Viewer.requestApps() },
                ui = { showUi = true; Viewer.requestUiTree() },
            )
        }
    }

    if (showApps) {
        ModalBottomSheet(onDismissRequest = { showApps = false }) {
            AppsSheet(
                apps = s.apps,
                loading = s.appsLoading,
                onRefresh = { Viewer.requestApps() },
                onLaunch = { pkg ->
                    Viewer.launchApp(pkg)
                    showApps = false
                },
            )
        }
    }

    if (showUi) {
        ModalBottomSheet(onDismissRequest = { showUi = false }) {
            UiTreeSheet(
                pkg = s.uiPkg,
                nodes = s.uiNodes,
                loading = s.uiLoading,
                videoPaused = s.videoPaused,
                onToggleVideo = { Viewer.pause(!s.videoPaused) },
                onRefresh = { Viewer.requestUiTree() },
                onScrollUp = { Viewer.scroll("up") },
                onScrollDown = { Viewer.scroll("down") },
                onTapNode = { node ->
                    Viewer.tap(node.cx, node.cy)
                },
                onType = {
                    showUi = false
                    typing = true
                },
            )
        }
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
private fun TopBar(s: ViewerState, onToggleVideo: () -> Unit, end: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    val rtt = s.stats?.rttMs ?: 0
    val color = when { !s.linkUp || s.stats == null -> Color(0xFF8391A8); s.videoPaused -> Color(0xFFFFC53D); rtt < 150 -> Color(0xFF3DD68C); rtt < 350 -> Color(0xFFFFC53D); else -> Color(0xFFFF8088) }
    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
    Text(
        when {
            !s.linkUp || s.stats == null -> "Connecting"
            s.videoPaused -> "Paused, $rtt ms"
            else -> "$rtt ms, ${if (s.stats.relayed) "relay" else "direct"}, ${s.stats.fps} fps"
        },
        Modifier.padding(start = 10.dp).weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onToggleVideo, enabled = s.linkUp && s.phase == ViewerPhase.Live) {
        Text(if (s.videoPaused) "Resume" else "Pause")
    }
    TextButton(end) { Text("End", color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun Controls(s: ViewerState, type: () -> Unit, apps: () -> Unit, ui: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), Arrangement.SpaceEvenly) {
    val on = s.canControl && s.linkUp
    Ctl(Icons.AutoMirrored.Rounded.ArrowBack, "Back", on) { Viewer.key("back") }
    Ctl(Icons.Rounded.RadioButtonUnchecked, "Home", on) { Viewer.key("home") }
    Ctl(Icons.Rounded.CropSquare, "Recents", on) { Viewer.key("recents") }
    Ctl(Icons.Rounded.Apps, "Apps", on, apps)
    Ctl(Icons.Rounded.AccountTree, "UI", on, ui)
    Ctl(Icons.Rounded.Keyboard, "Type", on, type)
    Ctl(Icons.Rounded.Notifications, "Alerts", on) { Viewer.key("notifications") }
}

@Composable
private fun RowScope.Ctl(icon: ImageVector, label: String, on: Boolean, click: () -> Unit) =
    TextButton(click, Modifier.weight(1f), on, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), contentPadding = PaddingValues(vertical = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }

@Composable
private fun AppsSheet(
    apps: List<RemoteApp>,
    loading: Boolean,
    onRefresh: () -> Unit,
    onLaunch: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps else apps.filter { it.name.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Client apps", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onRefresh, enabled = !loading) { Text("Refresh") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            placeholder = { Text("Search apps (e.g. WhatsApp)") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
        )
        if (loading && apps.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        } else if (filtered.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                Text("No matching apps found", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(filtered, key = { it.pkg }) { app ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onLaunch(app.pkg) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                    ) {
                        Text(app.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(app.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun UiTreeSheet(
    pkg: String,
    nodes: List<UiNode>,
    loading: Boolean,
    videoPaused: Boolean,
    onToggleVideo: () -> Unit,
    onRefresh: () -> Unit,
    onScrollUp: () -> Unit,
    onScrollDown: () -> Unit,
    onTapNode: (UiNode) -> Unit,
    onType: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("UI controls", style = MaterialTheme.typography.titleLarge)
                if (pkg.isNotEmpty()) Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onToggleVideo) { Text(if (videoPaused) "Resume video" else "Pause video") }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onRefresh, Modifier.weight(1f), enabled = !loading) { Text("Refresh") }
            OutlinedButton(onScrollUp, Modifier.weight(1f)) { Text("Scroll up") }
            OutlinedButton(onScrollDown, Modifier.weight(1f)) { Text("Scroll down") }
        }
        if (loading && nodes.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        } else if (nodes.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                Text("No readable UI items yet. Tap Refresh.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(nodes) { node ->
                    val tag = when {
                        node.editable -> "Input"
                        node.clickable -> "Button"
                        node.scrollable -> "Scroll"
                        else -> "Text"
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onTapNode(node)
                                if (node.editable) onType()
                            }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(node.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(tag, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                }
            }
        }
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
