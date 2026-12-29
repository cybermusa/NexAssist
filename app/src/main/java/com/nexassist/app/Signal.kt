package com.nexassist.app

import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException

/** The server address is read from the repository, so it can change without an app update. */
object ServerConfig {
    private const val URL = "https://raw.githubusercontent.com/${BuildConfig.REPO}/main/config.json"

    /** Calls back on the main thread with the address, or null when none is known. */
    fun load(done: (String?) -> Unit) {
        if (BuildConfig.SERVER_OVERRIDE.isNotEmpty()) return done(BuildConfig.SERVER_OVERRIDE)
        val req = Request.Builder().url(URL).cacheControl(CacheControl.FORCE_NETWORK).build()
        App.http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = finish()
            override fun onResponse(call: Call, response: Response) {
                val url = response.use {
                    runCatching { JSONObject(it.body!!.string()).getString("server") }.getOrDefault("")
                }
                if (url.startsWith("https://")) Prefs.server = url
                finish()
            }
            private fun finish() = onMain { done(Prefs.server.ifEmpty { null }) }
        })
    }
}

/**
 * Connection to the signaling server. It reconnects by itself and takes its place in the room
 * back, so a phone that moves between Wi-Fi and mobile data keeps its session.
 * Every callback arrives on the main thread.
 */
class Signal(
    private val role: String,
    private var code: String? = null,
    private val name: String = "",
    private val key: String = "",
    private val onMessage: (JSONObject) -> Unit,
    private val onLink: (up: Boolean) -> Unit,
    private val onFatal: (reason: String) -> Unit,
) {
    private var socket: WebSocket? = null
    private var token: String? = null
    private var up = false
    private var closed = false
    private var tries = 0
    private val outbox = ArrayDeque<String>()
    private val retry = Runnable { open() }

    fun start() = ServerConfig.load { url ->
        if (closed) return@load
        val base = url?.toHttpUrlOrNull()
        if (base == null) fatal("NexAssist can't reach its server yet. Check your internet connection and try again.")
        else { this.base = base; open() }
    }
    private lateinit var base: HttpUrl

    private fun open() {
        if (closed) return
        val url = base.newBuilder().encodedPath("/ws").addQueryParameter("role", role).apply {
            code?.let { addQueryParameter("code", it) }
            token?.let { addQueryParameter("token", it) }
            if (name.isNotEmpty()) addQueryParameter("name", name)
        }.build()
        val req = Request.Builder().url(url).apply {
            if (key.isNotEmpty()) header("Authorization", "Bearer $key")
        }.build()
        socket = App.http.newWebSocket(req, Listener())
    }

    fun send(msg: JSONObject) = onMain {
        if (closed) return@onMain
        if (!up || socket?.send(msg.toString()) != true) {
            if (outbox.size < 200) outbox.addLast(msg.toString())
        }
    }

    /** Try again now instead of waiting, for example when a new network appears. */
    fun nudge() = onMain {
        if (!closed && !up && token != null) {
            mainHandler.removeCallbacks(retry)
            socket?.cancel()
            tries = 0
            open()
        }
    }

    fun close(bye: Boolean) {
        if (closed) return
        closed = true
        mainHandler.removeCallbacks(retry)
        if (bye) socket?.send("""{"t":"bye"}""")
        socket?.close(1000, null)
    }

    private fun fatal(reason: String) {
        if (closed) return
        close(false)
        onFatal(reason)
    }

    private fun lost(ws: WebSocket, status: Int?, body: String?) {
        if (closed || ws !== socket) return
        val wasUp = up
        up = false
        if (status != null && status != 101) {
            val reason = when (body?.trim()) {
                "bad_key" -> "That operator key isn't right. Check it in your operator profile."
                "no_such_code" -> "No phone is waiting with that code. Ask for the code again."
                "in_use" -> "Someone else is already using that code."
                "rate_limited" -> "Too many attempts. Wait 10 minutes and try again."
                "server_not_set_up" -> "The server has no operator key yet. Finish the server setup first."
                "expired" -> "The session ended because the connection was lost for too long."
                else -> null
            }
            if (reason != null) return fatal(reason)
        }
        if (token == null && tries >= 2) return fatal("Can't connect. Check your internet connection and try again.")
        if (tries >= 40) return fatal("The connection was lost and couldn't be restored.")
        if (wasUp) onLink(false)
        val delay = longArrayOf(300, 1000, 2000, 4000).getOrElse(tries++) { 5000 }
        mainHandler.postDelayed(retry, delay)
    }

    private inner class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
            onMain {
                if (closed || webSocket !== socket) return@onMain
                val t = msg.optString("t")
                if (t == "code" || t == "waiting") {
                    token = msg.getString("token")
                    if (t == "code") code = msg.getString("code")
                    tries = 0
                    up = true
                    while (outbox.isNotEmpty()) webSocket.send(outbox.removeFirst())
                    onLink(true)
                }
                onMessage(msg)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            onMain { lost(webSocket, null, null) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code
            val body = runCatching { response?.body?.string() }.getOrNull()
            onMain { lost(webSocket, status, body) }
        }
    }
}

fun json(t: String, vararg pairs: Pair<String, Any?>) = JSONObject().put("t", t).apply { pairs.forEach { put(it.first, it.second) } }
