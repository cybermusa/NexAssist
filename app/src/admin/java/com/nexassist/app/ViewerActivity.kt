package com.nexassist.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.webrtc.EglBase
import org.webrtc.GlRectDrawer
import org.webrtc.RendererCommon
import org.webrtc.SurfaceEglRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) // white icons on the smoke
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Some phones slow their screen down for video. The fastest rate shows each picture sooner.
        ContextCompat.getDisplayOrDefault(this).let { d ->
            val now = d.mode
            val best = d.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }.maxByOrNull { it.refreshRate }
            window.attributes = window.attributes.apply { preferredDisplayModeId = (best ?: now).modeId }
        }
        setContent {
            NexTheme {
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
    val c = LocalContext.current
    val track by Viewer.video.collectAsStateWithLifecycle()
    val talk by Talk.state.collectAsStateWithLifecycle()
    val files by Share.list.collectAsStateWithLifecycle()
    var aspect by remember { mutableFloatStateOf(0f) }
    var typing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var showCall by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val fingers = remember { Fingers(Viewer::touch) { zoom = it } }
    BackHandler { if (typing) typing = false else leaving = true }

    val call = rememberMic { Viewer.micAllowed(); Talk.call() }
    val answer = rememberMic { Viewer.micAllowed(); Talk.answer() }
    val allowMic = rememberMic { if (c.micAllowed()) Viewer.micAllowed() else c.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }
    val pick = rememberPicker { Share.send(c, it); showFiles = true }
    // The call has just been answered, so get out of the way of their screen.
    LaunchedEffect(talk.phase) { showCall = talk.phase == TalkPhase.Calling || talk.phase == TalkPhase.Ringing }
    (c as? ComponentActivity)?.volumeControlStream = if (talk.phase == TalkPhase.On) AudioManager.STREAM_VOICE_CALL else AudioManager.USE_DEFAULT_STREAM_TYPE

    Backdrop {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TopBar(
                s, talk, files,
                call = { if (talk.phase == TalkPhase.Off) call() else showCall = true },
                share = { showFiles = true }, end = { leaving = true },
            )
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                track?.let { t ->
                    key(t) { RemoteScreen(t, fingers, Modifier.fillMaxSize().clipToBounds()) { aspect = it } } // zoomed in, it would cover the buttons
                }
                if (!s.linkUp || s.phase != ViewerPhase.Live || aspect == 0f) Row(
                    Modifier.glass(RoundedCornerShape(24.dp), solid = .9f).padding(horizontal = 22.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(if (s.linkUp) "Opening their screen" else if (aspect == 0f) "Connecting" else "Reconnecting", Modifier.padding(start = 14.dp), style = MaterialTheme.typography.bodyLarge)
                }
                if (zoom > 1f) Row(
                    Modifier.align(Alignment.TopCenter).padding(top = 10.dp).glass(CircleShape, solid = .86f, shadow = 6.dp).clickable(onClickLabel = "Show the whole screen") { fingers.zoom.reset() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("%.1fx".format(java.util.Locale.US, zoom), style = MaterialTheme.typography.labelLarge)
                    Icon(Icons.Rounded.ZoomOutMap, "Show the whole screen", Modifier.padding(start = 8.dp).size(18.dp))
                }
            }
            val asking = talk.phase == TalkPhase.Calling || files.any { it.mine && it.stage == Stage.Asking }
            val hint = when {
                !s.canControl -> "View only. Ask them to turn on remote control in NexAssist."
                asking -> "They have to answer this themselves, so your touch is paused until they do."
                else -> null
            }
            if (hint != null) Text(
                hint, Modifier.fillMaxWidth().padding(horizontal = 8.dp).glass(RoundedCornerShape(18.dp), MaterialTheme.colorScheme.tertiaryContainer, solid = .5f, shadow = 0.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            if (typing) TypeBar { typing = false } else Controls(s) { typing = true }
        }
    }

    if (leaving) Ask(
        "End this session?", "You'll need a new code to connect again.", yes = "End session", no = "Stay", danger = true,
        onYes = { leaving = false; Viewer.end(null) }, onNo = { leaving = false },
    )
    if (showCall && talk.phase != TalkPhase.Off) GlassDialog({ if (talk.phase != TalkPhase.Ringing) showCall = false }) { CallCard("", talk, answer, { Talk.mute(!talk.muted) }, allowMic) }
    else if (talk.phase == TalkPhase.Off && talk.notice != null) LaunchedEffect(talk.notice) { toast(c, talk.notice.orEmpty()); Talk.clearNotice() }
    if (showFiles) FilesDialog(Share::accept, pick) { showFiles = false }
    else files.lastOrNull { !it.mine && it.stage == Stage.Asking }?.let { t ->
        Ask(
            if (t.names.size == 1) "They want to send you a file" else "They want to send you ${t.names.size} files", offerText(t), yes = "Accept", no = "Decline", dismissible = false,
            onYes = { Share.accept(t); showFiles = true }, onNo = { Share.stop(t) },
        )
    }
}

@Composable
private fun TopBar(s: ViewerState, talk: TalkState, files: List<Transfer>, call: () -> Unit, share: () -> Unit, end: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    val rtt = s.stats?.rttMs ?: 0
    val color = when { !s.linkUp || s.stats == null -> Color(0xFF8391A8); rtt < 150 -> Color(0xFF3DD68C); rtt < 350 -> Color(0xFFFFC53D); else -> Color(0xFFFF8088) }
    Row(Modifier.weight(1f)) {
        Row(Modifier.height(40.dp).glass(CircleShape, shadow = 0.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Text(
                when {
                    !s.linkUp || s.stats == null -> "Connecting"
                    talk.phase == TalkPhase.On -> "$rtt ms, ${s.stats.fps} fps" // the call timer needs the room
                    else -> "$rtt ms, ${if (s.stats.relayed) "relay" else "direct"}, ${s.stats.fps} fps"
                },
                Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (talk.possible) when (talk.phase) {
        TalkPhase.Off -> RoundButton(Icons.Rounded.Call, "Talk", enabled = s.linkUp, onClick = call)
        TalkPhase.On -> Row(
            Modifier.height(40.dp).paint(Green, CircleShape).clickable(onClickLabel = "Open the call", onClick = call).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (talk.muted || talk.listenOnly) Icons.Rounded.MicOff else Icons.Rounded.Call, null, Modifier.size(17.dp), tint = Color.White)
            Text(callTime(talk.since), Modifier.padding(start = 6.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        else -> RoundButton(Icons.Rounded.Call, "Calling", color = Green, onClick = call)
    }
    val canSend by Share.possible.collectAsStateWithLifecycle()
    if (canSend) {
        val moving = files.firstOrNull { it.stage == Stage.Moving }
        Box(contentAlignment = Alignment.Center) {
            RoundButton(Icons.Rounded.AttachFile, "Files", enabled = s.linkUp, onClick = share)
            if (moving != null) CircularProgressIndicator({ if (moving.total > 0) moving.moved.toFloat() / moving.total else .3f }, Modifier.size(40.dp), strokeWidth = 2.5.dp, trackColor = Color.Transparent)
        }
    }
    Row(Modifier.height(40.dp).paint(Red, CircleShape).clickable(onClick = end).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("End", color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Controls(s: ViewerState, type: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp).glass(RoundedCornerShape(26.dp), shadow = 0.dp).padding(horizontal = 4.dp), Arrangement.SpaceEvenly,
) {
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
    TextButton(click, Modifier.weight(1f), on, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), contentPadding = PaddingValues(vertical = 7.dp)) {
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp).glass(RoundedCornerShape(26.dp), shadow = 0.dp).padding(8.dp)) {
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

@Composable
private fun RemoteScreen(track: VideoTrack, fingers: Fingers, modifier: Modifier, onAspect: (Float) -> Unit) = AndroidView(
    modifier = modifier,
    factory = { c -> RemoteView(c, fingers, onAspect).also { track.addSink(it.picture) } },
    onRelease = { v -> runCatching { track.removeSink(v.picture) }; v.picture.release() },
)

/** Their screen, as large as fits, and the fingers on it. Zoomed in, it also uses the space beside it. */
@SuppressLint("ViewConstructor")
private class RemoteView(c: Context, private val fingers: Fingers, onAspect: (Float) -> Unit) : FrameLayout(c) {
    private var aspect = 0f
    val picture: PictureView = PictureView(c) { aspect = it; requestLayout(); onAspect(it) }

    init {
        addView(picture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        picture.pivotX = 0f
        picture.pivotY = 0f
        fingers.zoom.onChange = { z ->
            picture.scaleX = z.scale
            picture.scaleY = z.scale
            picture.translationX = z.x
            picture.translationY = z.y
        }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        val wide = aspect * h > w
        picture.layoutParams.width = if (aspect == 0f || wide) w else (h * aspect).toInt()
        picture.layoutParams.height = if (aspect == 0f || !wide) h else (w / aspect).toInt()
        super.onMeasure(widthSpec, heightSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        fingers.zoom.size(picture.width.toFloat(), picture.height.toFloat())
    }

    override fun onDetachedFromWindow() { fingers.zoom.onChange = {}; super.onDetachedFromWindow() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val up = e.actionMasked == MotionEvent.ACTION_POINTER_UP
        val at = (0 until e.pointerCount).filter { !(up && it == e.actionIndex) }.map { e.getX(it) - picture.left to e.getY(it) - picture.top }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> at[0].let { (x, y) -> if (fingers.zoom.covers(x, y)) fingers.down(x, y, e.eventTime) }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> fingers.count(at)
            MotionEvent.ACTION_MOVE -> fingers.move(at, e.eventTime)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> fingers.up(at[0].first, at[0].second)
        }
        return true
    }
}

/**
 * Draws the video at its own full size and lets the display chip fit it to the screen, so zooming in
 * shows the detail that is really there and costs nothing extra.
 */
@SuppressLint("ViewConstructor")
private class PictureView(c: Context, onAspect: (Float) -> Unit) : SurfaceView(c), VideoSink {
    private val renderer = SurfaceEglRenderer("their screen")

    init {
        renderer.init(Rtc.egl.eglBaseContext, object : RendererCommon.RendererEvents {
            override fun onFirstFrameRendered() {}
            override fun onFrameResolutionChanged(w: Int, h: Int, rotation: Int) {
                val turned = rotation % 180 != 0
                val pw = if (turned) h else w
                val ph = if (turned) w else h
                onMain { holder.setFixedSize(pw, ph); onAspect(pw.toFloat() / ph) }
            }
        }, EglBase.CONFIG_PLAIN, GlRectDrawer())
        holder.addCallback(renderer)
    }

    override fun onFrame(frame: VideoFrame) = renderer.onFrame(frame)
    fun release() = renderer.release()
}
