package com.nexassist.app

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.RtpParameters
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import kotlin.math.min

enum class HostPhase { Idle, Connecting, Waiting, Requested, Starting, Live }

data class HostState(
    val phase: HostPhase = HostPhase.Idle,
    val code: String = "",
    val helper: String = "",
    val linkUp: Boolean = true,
    val notice: String? = null,
)

/** Runs on the phone being helped: shows the code, asks for consent, then shares the screen. */
class HostService : Service() {
    private var signal: Signal? = null
    private var peer: Peer? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var frames: SteadyFrames? = null
    private var awake: PowerManager.WakeLock? = null
    private var textures: SurfaceTextureHelper? = null
    private var projection: Intent? = null
    private var viewerFps = 30
    private var weak = false
    private var viewerLimit = Int.MAX_VALUE to Int.MAX_VALUE
    private var heat = 0
    private var paused = false
    private var captureW = 0
    private var captureH = 0
    private val scope = MainScope()
    private var type = 0
    private var thermal: PowerManager.OnThermalStatusChangedListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (signal == null) begin()
            ACCEPT -> accept(intent)
            REJECT -> reject()
            STOP -> end(null)
            // From the notification. The helper can open the notification panel too, so check whose tap it was.
            YES -> if (ControlService.byOwner()) prompt(Talk.state.value, Share.list.value)?.let { yes(this, it) }
            NO -> prompt(Talk.state.value, Share.list.value)?.let(::no)
            MIC -> addMicrophone()
            else -> if (signal == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        current = this
        state.value = HostState(HostPhase.Connecting)
        foreground(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, "Waiting for your helper", "Keep NexAssist open and read them the code")
        signal = Signal("client", onMessage = ::onSignal, onLink = { up -> if (state.value.phase != HostPhase.Live) update { copy(linkUp = up) } }, onFatal = ::end).also { it.start() }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        getSystemService(DisplayManager::class.java).registerDisplayListener(display, mainHandler)
        scope.launch { combine(Talk.state, Share.list, front) { t, l, f -> prompt(t, l) to f }.distinctUntilChanged().collect { (p, f) -> ask(p, f) } }
        scope.launch {
            combine(Talk.state, state) { t, s -> (t.phase == TalkPhase.On) to (s.phase == HostPhase.Live) }.distinctUntilChanged().collect { (talking, live) ->
                if (live) notify(SESSION_ID, session("Sharing your screen", if (talking) "You're talking with ${state.value.helper}" else sharing()))
            }
        }
    }

    private fun sharing() = "${state.value.helper} is helping. Tap Stop to end it."

    /** Puts a question where the owner will see it: in the app, over other apps, or as a notification. */
    private fun ask(p: Prompt?, inApp: Boolean) {
        val control = ControlService.instance
        control?.held = p != null
        control?.show(p.takeIf { !inApp }, state.value.helper)
        if (p == null || inApp || control != null) return getSystemService(NotificationManager::class.java).cancel(PROMPT_ID)
        fun action(a: String, code: Int) = PendingIntent.getService(this, code, act(a), PendingIntent.FLAG_IMMUTABLE)
        notify(
            PROMPT_ID,
            notification(CHANNEL_REQUEST, p.title(state.value.helper), p.detail(), MainActivity::class.java)
                .setAutoCancel(true).setPriority(android.app.Notification.PRIORITY_HIGH)
                .addAction(0, p.no, action(NO, 2)).addAction(0, p.yes, action(YES, 3)).build(),
        )
    }

    private fun onSignal(m: JSONObject) {
        when (m.optString("t")) {
            "code" -> update {
                if (phase == HostPhase.Connecting) copy(phase = HostPhase.Waiting, code = m.getString("code"))
                else copy(code = m.getString("code"))
            }
            "request" -> {
                update { copy(phase = HostPhase.Requested, helper = m.getString("name"), notice = null) }
                notify(
                    REQUEST_ID,
                    notification(CHANNEL_REQUEST, "${m.getString("name")} wants to help", "Open NexAssist to allow or decline", MainActivity::class.java)
                        .setAutoCancel(true).setPriority(android.app.Notification.PRIORITY_HIGH).build()
                )
            }
            "request_cancelled" -> {
                clearRequest()
                if (state.value.phase == HostPhase.Requested || state.value.phase == HostPhase.Starting) {
                    releaseMedia()
                    update { copy(phase = HostPhase.Waiting, helper = "", notice = "Your helper cancelled the request.") }
                }
            }
            "ready" -> startSharing(m)
            "expired" -> end("This code expired. Get a new one when your helper is ready.")
            "bye" -> end("The session has ended.")
            // Only the server connection dropped. The phones talk directly, so the session carries on.
            "peer_lost" -> {}
            "peer_back" -> peer?.restartIfDown()
            else -> peer?.onSignal(m)
        }
    }

    private fun accept(intent: Intent) {
        val data = IntentCompat.getParcelableExtra(intent, "data", Intent::class.java)
        if (state.value.phase != HostPhase.Requested || data == null) return
        clearRequest()
        // Android requires this service type before screen capture may start.
        // The microphone is declared here too, because Android refuses it later when the owner is in another app.
        // It stays closed until the owner answers or starts a call.
        val screen = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        val both = if (Build.VERSION.SDK_INT >= 30 && micAllowed()) screen or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else screen
        runCatching { foreground(both, "Sharing your screen", sharing()) }.onFailure { foreground(screen, "Sharing your screen", sharing()) }
        projection = data
        update { copy(phase = HostPhase.Starting) }
        signal?.send(json("accept"))
    }

    private fun reject() {
        clearRequest()
        if (state.value.phase != HostPhase.Requested) return
        signal?.send(json("reject"))
        update { copy(phase = HostPhase.Waiting, helper = "") }
    }

    private fun startSharing(ready: JSONObject) {
        val data = projection ?: return
        if (peer != null) return
        val factory = Rtc.factory(this)
        val src = factory.createVideoSource(false).also { source = it }
        val tex = SurfaceTextureHelper.create("capture", Rtc.egl.eglBaseContext).also { textures = it }
        val cap = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
            override fun onStop() = onMain { if (capturer != null) end("Screen sharing was stopped.") }
        }).also { capturer = it }
        val steady = SteadyFrames(src.capturerObserver, tex).also { it.paused = paused; frames = it }
        cap.initialize(tex, this, steady)
        val (w, h) = captureSize()
        captureW = w
        captureH = h
        try {
            cap.startCapture(w, h, 60)
        } catch (e: Exception) {
            return end("This phone didn't allow screen sharing. Please try again.")
        }
        val vt = factory.createVideoTrack("screen", src).also { track = it }
        peer = Peer(
            this, ready.getJSONArray("ice"), true, signal!!,
            onControl = ::onControl,
            onConnected = { up -> update { copy(linkUp = up) }; if (up) tune() },
            onStats = { s -> Picture.weak(weak, s.sendBps).let { if (it != weak) { weak = it; tune() } } },
            onFile = Share::onMessage,
        ).also {
            Talk.attach(PhoneVoice(this, it), it::control)
            Share.attach(this, it)
            it.startAsHost(vt)
        }
        update { copy(phase = HostPhase.Live, linkUp = false) }
        // If the screen went off, the helper would lose the picture and the phone would lock.
        @Suppress("DEPRECATION")
        awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "NexAssist:session")
            .also { it.acquire(4 * 60 * 60 * 1000L) }
        ControlService.instance?.beginSession(state.value.helper, ::stopFromChip)
        if (Build.VERSION.SDK_INT >= 29) {
            val pm = getSystemService(PowerManager::class.java)
            val l = PowerManager.OnThermalStatusChangedListener { s -> onMain { heat = s; tune() } }
            thermal = l
            pm.addThermalStatusListener(l)
        }
    }

    private fun stopFromChip() = end(null)

    private fun onControl(m: JSONObject) {
        val a = m.optString("a")
        when (a) {
            "open" -> { sendState(); peer?.control(JSONObject().put("a", "caps").put("talk", true).put("files", true)) }
            "caps" -> {
                if (m.optBoolean("talk")) Talk.possible()
                if (m.optBoolean("files")) { peer?.openFiles(); Share.possible.value = true }
            }
            "talk" -> Talk.onMessage(m)
            "d", "m", "u" -> toScreen(m)?.let { (x, y) -> ControlService.instance?.touch(a, x, y) }
            "screen" -> {
                val w = m.optInt("w")
                val h = m.optInt("h")
                viewerFps = m.optInt("fps", 30).coerceIn(15, 60)
                if (w > 0 && h > 0) { viewerLimit = w to h; resize() }
                tune()
            }
            "pause" -> { paused = m.optBoolean("on"); frames?.paused = paused; tune() }
            else -> ControlService.instance?.perform(m)
        }
    }

    private fun sendState() {
        peer?.control(JSONObject().put("a", "state").put("control", ControlService.instance != null))
    }

    // Picture size, frame rate and heat

    private fun displaySize(): Pair<Int, Int> {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
        return dm.widthPixels to dm.heightPixels
    }

    private fun captureSize(): Pair<Int, Int> {
        val (w, h) = displaySize()
        return Picture.size(w, h) { a, b -> a <= viewerLimit.first && b <= viewerLimit.second && Picture.canEncode(a, b) }
    }

    /** Turns a position in the shared picture into a pixel on the real screen. */
    private fun toScreen(m: JSONObject): Pair<Float, Float>? {
        val x = m.optDouble("x")
        val y = m.optDouble("y")
        if (x.isNaN() || y.isNaN() || captureW == 0) return null
        val (w, h) = displaySize()
        val scale = min(captureW.toFloat() / w, captureH.toFloat() / h)
        val px = (x.toFloat() * captureW - (captureW - w * scale) / 2) / scale
        val py = (y.toFloat() * captureH - (captureH - h * scale) / 2) / scale
        return px.coerceIn(0f, w - 1f) to py.coerceIn(0f, h - 1f)
    }

    private fun resize() {
        val cap = capturer ?: return
        val (w, h) = captureSize()
        if (w == captureW && h == captureH) return
        captureW = w
        captureH = h
        runCatching { cap.changeCaptureFormat(w, h, 60) }
    }

    /** Keeps the picture sharp in every case. A weak network or a warm phone lowers the frame rate, never the size. */
    private fun tune() {
        val sender = peer?.sender ?: return
        val fps = Picture.fps(heat, weak, minOf(viewerFps, Picture.encodeFps(captureW, captureH)))
        val share = when { heat >= 4 -> 0.5; heat == 3 -> 0.6; heat == 2 -> 0.8; else -> 1.0 }
        val p = sender.parameters
        p.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
        p.encodings.forEach {
            it.active = !paused
            it.maxFramerate = fps
            it.maxBitrateBps = (Picture.MAX_BPS * share).toInt()
        }
        sender.parameters = p
    }

    private val display = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) resize() }
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        private var first = true
        override fun onAvailable(n: Network) {
            if (first) { first = false; return }
            signal?.nudge()
        }
    }

    // Ending

    private fun releaseMedia() {
        ControlService.instance?.endSession()
        Talk.detach()
        Share.detach()
        if (Build.VERSION.SDK_INT >= 29) thermal?.let { getSystemService(PowerManager::class.java).removeThermalStatusListener(it) }
        thermal = null
        peer?.close()
        peer = null
        val cap = capturer
        capturer = null
        cap?.let { runCatching { it.stopCapture() }; it.dispose() }
        track?.dispose()
        track = null
        source?.dispose()
        source = null
        textures?.dispose()
        textures = null
        projection = null
        frames = null
        paused = false
        weak = false
        viewerFps = 30
        awake?.let { if (it.isHeld) it.release() }
        awake = null
    }

    private fun end(notice: String?) {
        if (signal != null) {
            releaseMedia()
            signal?.close(true)
            signal = null
            runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
            getSystemService(DisplayManager::class.java).unregisterDisplayListener(display)
            state.value = HostState(notice = notice)
        }
        clearRequest()
        getSystemService(NotificationManager::class.java).cancel(PROMPT_ID)
        current = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        end(null)
        scope.cancel()
        super.onDestroy()
    }

    private inline fun update(f: HostState.() -> HostState) { state.value = state.value.f() }

    private fun foreground(type: Int, title: String, text: String) {
        ServiceCompat.startForeground(this, SESSION_ID, session(title, text), type)
        this.type = type
    }

    private fun session(title: String, text: String): android.app.Notification {
        val stop = PendingIntent.getService(this, 1, act(STOP), PendingIntent.FLAG_IMMUTABLE)
        return notification(CHANNEL_SESSION, title, text, MainActivity::class.java).setOngoing(true).addAction(0, "Stop", stop).build()
    }

    /** The owner has just allowed the microphone while looking at the app, which is when Android lets a service claim it. */
    private fun addMicrophone() {
        val mic = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (state.value.phase == HostPhase.Live && Build.VERSION.SDK_INT >= 30 && type and mic == 0 && micAllowed()) {
            runCatching { foreground(type or mic, "Sharing your screen", sharing()) }
        }
        Talk.micAllowed()
    }

    private fun notify(id: Int, n: android.app.Notification) =
        getSystemService(NotificationManager::class.java).notify(id, n)

    private fun clearRequest() = getSystemService(NotificationManager::class.java).cancel(REQUEST_ID)

    companion object {
        private const val START = "start"
        private const val ACCEPT = "accept"
        private const val REJECT = "reject"
        private const val STOP = "stop"
        private const val YES = "yes"
        private const val NO = "no"
        private const val MIC = "mic"
        private const val SESSION_ID = 1
        private const val REQUEST_ID = 2
        private const val PROMPT_ID = 4

        val state = MutableStateFlow(HostState())
        /** Whether the owner is looking at this app right now. */
        val front = MutableStateFlow(false)
        private var current: HostService? = null

        private fun Context.act(action: String, more: Intent.() -> Unit = {}) =
            Intent(this, HostService::class.java).setAction(action).apply(more)

        fun start(c: Context) { ContextCompat.startForegroundService(c, c.act(START)) }
        fun reject(c: Context) { c.startService(c.act(REJECT)) }
        fun stop(c: Context) { if (current != null) c.startService(c.act(STOP)) }
        fun micAllowed(c: Context) { if (current != null) c.startService(c.act(MIC)) }

        /** Runs [action] only for the owner's own tap, never for one the helper made from their phone. */
        fun byOwner(c: Context, action: () -> Unit) {
            if (ControlService.byOwner()) action() else toast(c, "The owner of this phone has to tap this")
        }

        fun yes(c: Context, p: Prompt) {
            if (p.file != null) Share.accept(p.file)
            else {
                Talk.answer()
                // They can listen right away. The app then offers to turn the microphone on.
                if (!c.micAllowed()) c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        fun no(p: Prompt) { if (p.file != null) Share.stop(p.file) else Talk.hangUp() }

        fun accept(c: Context, result: Int, data: Intent?) {
            if (result == Activity.RESULT_OK && data != null) c.startService(c.act(ACCEPT) { putExtra("data", data) })
            else reject(c)
        }

        /** The owner switched remote control on or off, possibly in the middle of a session. */
        fun onControlAvailable() {
            val s = current ?: return
            if (state.value.phase != HostPhase.Live) return
            ControlService.instance?.beginSession(state.value.helper, s::stopFromChip)
            s.ask(prompt(Talk.state.value, Share.list.value), front.value)
            s.sendState()
        }
    }
}
