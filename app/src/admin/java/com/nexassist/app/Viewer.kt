package com.nexassist.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.webrtc.VideoTrack

enum class ViewerPhase { Idle, Connecting, Asking, Starting, Live }

data class RemoteApp(val pkg: String, val name: String)

data class UiNode(
    val text: String,
    val desc: String,
    val hint: String,
    val cx: Float,
    val cy: Float,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
) {
    val label: String
        get() = when {
            text.isNotEmpty() -> text
            desc.isNotEmpty() -> desc
            hint.isNotEmpty() -> hint
            editable -> "Text input"
            else -> "Control"
        }
}

data class ViewerState(
    val phase: ViewerPhase = ViewerPhase.Idle,
    val linkUp: Boolean = true,
    val canControl: Boolean = true,
    val stats: LinkStats? = null,
    val notice: String? = null,
    val apps: List<RemoteApp> = emptyList(),
    val appsLoading: Boolean = false,
    val uiPkg: String = "",
    val uiNodes: List<UiNode> = emptyList(),
    val uiLoading: Boolean = false,
    val videoPaused: Boolean = false,
)

/** The helper's side of a session. */
object Viewer {
    val state = MutableStateFlow(ViewerState())
    val video = MutableStateFlow<VideoTrack?>(null)
    private var signal: Signal? = null
    private var peer: Peer? = null
    private val pendingApps = ArrayList<RemoteApp>()
    private lateinit var app: Context

    fun connect(c: Context, code: String) {
        if (signal != null) return
        app = c.applicationContext
        pendingApps.clear()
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
                ).also { it.startAsViewer() }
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
            "open" -> Picture.decodeLimit()?.let { (w, h) -> send(JSONObject().put("a", "screen").put("w", w).put("h", h).put("fps", Picture.decodeFps())) }
            "state" -> update { copy(canControl = m.optBoolean("control")) }
            "apps_start" -> {
                pendingApps.clear()
                update { copy(appsLoading = true) }
            }
            "apps_chunk" -> {
                val arr = m.optJSONArray("items") ?: return
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val pkg = o.optString("p")
                    val name = o.optString("n")
                    if (pkg.isNotEmpty() && name.isNotEmpty()) pendingApps.add(RemoteApp(pkg, name))
                }
            }
            "apps_end" -> {
                val loaded = pendingApps.toList()
                pendingApps.clear()
                update { copy(apps = loaded, appsLoading = false) }
            }
            "launched" -> {
                val ok = m.optBoolean("ok")
                val pkg = m.optString("p")
                update { copy(notice = if (ok) "Opened $pkg" else "Could not open $pkg") }
            }
            "ui" -> {
                val pkg = m.optString("pkg")
                val arr = m.optJSONArray("nodes")
                val parsed = ArrayList<UiNode>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        parsed.add(
                            UiNode(
                                text = o.optString("t"),
                                desc = o.optString("d"),
                                hint = o.optString("h"),
                                cx = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                                cy = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
                                clickable = o.optBoolean("c"),
                                editable = o.optBoolean("e"),
                                scrollable = o.optBoolean("s"),
                            )
                        )
                    }
                }
                update { copy(uiPkg = pkg, uiNodes = parsed, uiLoading = false) }
            }
        }
    }

    fun touch(kind: String, x: Float, y: Float) = send(JSONObject().put("a", kind).put("x", x.toDouble()).put("y", y.toDouble()))
    fun tap(x: Float, y: Float) {
        touch("d", x, y)
        touch("u", x, y)
    }
    fun key(k: String) = send(JSONObject().put("a", "key").put("k", k))
    fun text(s: String) = send(JSONObject().put("a", "text").put("s", s))
    fun edit(a: String) = send(JSONObject().put("a", a))
    fun scroll(dir: String) = send(JSONObject().put("a", "scroll").put("dir", dir))
    fun requestApps() {
        update { copy(appsLoading = true) }
        send(JSONObject().put("a", "apps"))
    }
    fun launchApp(pkg: String) = send(JSONObject().put("a", "launch").put("p", pkg))
    fun requestUiTree() {
        update { copy(uiLoading = true) }
        send(JSONObject().put("a", "ui"))
    }

    /** No point in sending video nobody is looking at: it saves data and heat on both phones. */
    fun pause(on: Boolean) {
        update { copy(videoPaused = on) }
        send(JSONObject().put("a", "pause").put("on", on))
    }

    private fun send(m: JSONObject) { peer?.control(m) }

    fun end(notice: String?) {
        if (signal == null) return
        video.value = null
        pendingApps.clear()
        peer?.close()
        peer = null
        signal?.close(true)
        signal = null
        runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        app.stopService(Intent(app, ViewerService::class.java))
        state.value = ViewerState(notice = notice)
    }

    fun clearNotice() = update { copy(notice = null) }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { signal?.nudge() }
    }

    private inline fun update(f: ViewerState.() -> ViewerState) { state.value = state.value.f() }
}

/** Only keeps the app running while the helper switches to another app, such as a phone call. */
class ViewerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, 3,
            notification(CHANNEL_SESSION, "Support session open", "Tap to return to the other phone", ViewerActivity::class.java)
                .setOngoing(true).build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        if (Viewer.state.value.phase == ViewerPhase.Idle) stopSelf()
        return START_NOT_STICKY
    }
}
