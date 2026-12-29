package com.nexassist.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.webrtc.VideoTrack

enum class ViewerPhase { Idle, Connecting, Asking, Starting, Live }

data class ViewerState(
    val phase: ViewerPhase = ViewerPhase.Idle,
    val linkUp: Boolean = true,
    val canControl: Boolean = true,
    val stats: LinkStats? = null,
    val notice: String? = null,
)

/** The helper's side of a session. */
object Viewer {
    val state = MutableStateFlow(ViewerState())
    val video = MutableStateFlow<VideoTrack?>(null)
    private var signal: Signal? = null
    private var peer: Peer? = null
    private lateinit var app: Context

    fun connect(c: Context, code: String) {
        if (signal != null) return
        app = c.applicationContext
        state.value = ViewerState(ViewerPhase.Connecting)
        signal = Signal(
            "helper", code, Prefs.operatorName, Prefs.operatorKey,
            onMessage = ::onSignal,
            onLink = { up -> if (!up && state.value.phase != ViewerPhase.Live) update { copy(linkUp = false) } },
            onFatal = ::end,
        ).also { it.start() }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        ContextCompat.startForegroundService(app, Intent(app, ViewerService::class.java))
    }

    internal fun onSignal(m: JSONObject) {
        when (m.optString("t")) {
            "waiting" -> if (state.value.phase == ViewerPhase.Connecting) update { copy(phase = ViewerPhase.Asking) }
            "rejected" -> end("The request was declined.")
            "ready" -> if (peer == null) {
                update { copy(phase = ViewerPhase.Starting) }
                peer = Peer(
                    app, m.getJSONArray("ice"), false, signal!!,
                    onControl = ::onControl,
                    onVideo = { video.value = it },
                    onConnected = { up -> update { copy(phase = if (up) ViewerPhase.Live else phase, linkUp = up) } },
                    onStats = { update { copy(stats = it) } },
                    onFile = Share::onMessage,
                ).also {
                    Talk.attach(PhoneVoice(app, it), it::control)
                    Share.attach(app, it)
                    it.startAsViewer()
                }
            }
            "bye", "expired" -> end("The session has ended.")
            // Only the server connection dropped. The phones talk directly, so the session carries on.
            "peer_lost" -> {}
            "peer_back" -> peer?.restartIfDown()
            else -> peer?.onSignal(m)
        }
    }

    private fun onControl(m: JSONObject) {
        when (m.optString("a")) {
            "open" -> {
                Picture.decodeLimit()?.let { (w, h) -> send(JSONObject().put("a", "screen").put("w", w).put("h", h).put("fps", Picture.decodeFps())) }
                send(JSONObject().put("a", "caps").put("talk", true).put("files", true))
            }
            "caps" -> {
                if (m.optBoolean("talk")) Talk.possible()
                if (m.optBoolean("files")) Share.possible.value = true
            }
            "talk" -> Talk.onMessage(m)
            "state" -> update { copy(canControl = m.optBoolean("control")) }
        }
    }

    fun touch(kind: String, x: Float, y: Float) = send(JSONObject().put("a", kind).put("x", x.toDouble()).put("y", y.toDouble()))
    fun key(k: String) = send(JSONObject().put("a", "key").put("k", k))
    fun text(s: String) = send(JSONObject().put("a", "text").put("s", s))
    fun edit(a: String) = send(JSONObject().put("a", a))

    /** No point in sending video nobody is looking at: it saves data and heat on both phones. */
    fun pause(on: Boolean) = send(JSONObject().put("a", "pause").put("on", on))

    private fun send(m: JSONObject) { peer?.control(m) }

    fun end(notice: String?) {
        if (signal == null) return
        video.value = null
        Talk.detach()
        Share.detach()
        peer?.close()
        peer = null
        signal?.close(true)
        signal = null
        runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        app.stopService(Intent(app, ViewerService::class.java))
        state.value = ViewerState(notice = notice)
    }

    /** The helper has just allowed the microphone. */
    fun micAllowed() {
        if (signal != null) runCatching { app.startService(Intent(app, ViewerService::class.java)) }
        Talk.micAllowed()
    }

    fun clearNotice() = update { copy(notice = null) }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { signal?.nudge() }
    }

    private inline fun update(f: ViewerState.() -> ViewerState) { state.value = state.value.f() }
}

/** Keeps the app running, and a call audible, while the helper switches to another app. */
class ViewerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification(CHANNEL_SESSION, "Support session open", "Tap to return to the other phone", ViewerActivity::class.java).setOngoing(true).build()
        val plain = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        // Android only lets a service use the microphone in the background if it says so while the app is on screen.
        val mic = if (Build.VERSION.SDK_INT >= 30 && micAllowed()) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        runCatching { ServiceCompat.startForeground(this, 3, n, plain or mic) }.onFailure { ServiceCompat.startForeground(this, 3, n, plain) }
        if (Viewer.state.value.phase == ViewerPhase.Idle) stopSelf()
        return START_NOT_STICKY
    }
}
