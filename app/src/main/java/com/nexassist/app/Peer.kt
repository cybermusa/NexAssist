package com.nexassist.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.CandidatePairChangeEvent
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpCapabilities
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import java.nio.ByteBuffer

object Rtc {
    val egl: EglBase by lazy { EglBase.create() }
    private var made: PeerConnectionFactory? = null

    // Built for remote control rather than films: show each picture the moment it arrives instead of
    // buffering for smoothness, and don't let pictures queue up on the sending phone.
    private const val LOW_DELAY =
        "WebRTC-ForceSendPlayoutDelay/min_ms:0,max_ms:0/WebRTC-Video-Pacing/factor:2.5,max_delay:300ms/"

    fun factory(c: Context): PeerConnectionFactory = made ?: run {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(c.applicationContext).setFieldTrials(LOW_DELAY).createInitializationOptions()
        )
        PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, false))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
            .also { made = it }
    }
}

data class LinkStats(val rttMs: Int, val relayed: Boolean, val fps: Int, val sendBps: Int = 0)

/** One direct phone-to-phone connection: screen video one way, control messages both ways. */
class Peer(
    context: Context,
    ice: JSONArray,
    private val host: Boolean,
    private val signal: Signal,
    private val onControl: (JSONObject) -> Unit,
    private val onVideo: (VideoTrack) -> Unit = {},
    private val onConnected: (Boolean) -> Unit,
    private val onStats: (LinkStats) -> Unit = {},
) {
    private val factory = Rtc.factory(context)
    private var channel: DataChannel? = null
    private var closed = false
    private var hasRemote = false
    private var making = false
    private val early = ArrayList<IceCandidate>()
    var sender: RtpSender? = null
        private set
    private var countedBytes = 0L
    private var unsentBytes = 0L
    private var ticks = 0

    private val pc: PeerConnection = factory.createPeerConnection(
        PeerConnection.RTCConfiguration(parseIce(ice)).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            // Keep looking for better routes, so moving to another network doesn't end the session.
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceCandidatePoolSize = 1
            iceConnectionReceivingTimeout = 5000 // mobile data often pauses for a few seconds
        },
        Observer(),
    ) ?: error("Could not create the connection")

    private val restartCheck = Runnable { if (!closed && !connected) restart() }
    private var connected = false
    private val showLost = Runnable { if (!closed && !connected) onConnected(false) }

    fun startAsHost(track: VideoTrack) {
        channel = pc.createDataChannel("control", DataChannel.Init()).also(::listen)
        val tx = pc.addTransceiver(track, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY))
        sender = tx.sender
        // H.264 first: nearly every phone encodes and decodes it in hardware, which keeps both phones cool.
        val codecs = factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs
        fun rank(c: RtpCapabilities.CodecCapability) = when (c.name.uppercase()) { "H264" -> 0; "VP8" -> 1; "VP9", "AV1", "H265" -> 9; else -> 2 }
        runCatching { tx.setCodecPreferences(codecs.filter { rank(it) < 9 }.sortedBy(::rank)) }
        pc.setBitrate(null, Picture.START_BPS, Picture.MAX_BPS)
        offer(false)
        startStats()
    }

    fun startAsViewer() = startStats()

    private fun offer(restart: Boolean) {
        if (closed || making) return
        making = true
        val mc = MediaConstraints()
        if (restart) mc.mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        pc.createOffer(sdp { desc ->
            pc.setLocalDescription(sdp {
                making = false
                signal.send(json("offer", "sdp" to desc!!.description))
            }, desc)
        }, mc)
    }

    /** Finds a new route after the old one stopped working. The host always makes the offer. */
    fun restart() {
        if (closed) return
        if (host) offer(true) else signal.send(json("restart"))
        mainHandler.removeCallbacks(restartCheck)
        mainHandler.postDelayed(restartCheck, 6000)
    }

    fun restartIfDown() { if (!connected) restart() }

    fun onSignal(msg: JSONObject) {
        if (closed) return
        when (msg.optString("t")) {
            "offer" -> if (!host) pc.setRemoteDescription(sdp {
                flushEarly()
                pc.createAnswer(sdp { desc ->
                    pc.setLocalDescription(sdp { signal.send(json("answer", "sdp" to desc!!.description)) }, desc)
                }, MediaConstraints())
            }, SessionDescription(SessionDescription.Type.OFFER, msg.getString("sdp")))

            "answer" -> if (host) pc.setRemoteDescription(
                sdp { flushEarly() }, SessionDescription(SessionDescription.Type.ANSWER, msg.getString("sdp"))
            )

            "ice" -> {
                val c = IceCandidate(msg.getString("mid"), msg.getInt("line"), msg.getString("c"))
                if (hasRemote) pc.addIceCandidate(c) else early.add(c)
            }

            "restart" -> if (host) offer(true)
        }
    }

    private fun flushEarly() {
        hasRemote = true
        early.forEach(pc::addIceCandidate)
        early.clear()
    }

    fun control(msg: JSONObject) {
        val ch = channel ?: return
        if (closed || ch.state() != DataChannel.State.OPEN) return
        ch.send(DataChannel.Buffer(ByteBuffer.wrap(msg.toString().toByteArray()), false))
    }

    private fun listen(ch: DataChannel) = ch.registerObserver(object : DataChannel.Observer {
        override fun onBufferedAmountChange(previous: Long) {}
        override fun onStateChange() = onMain {
            if (!closed && ch.state() == DataChannel.State.OPEN) onControl(JSONObject().put("a", "open"))
        }
        override fun onMessage(buffer: DataChannel.Buffer) {
            val bytes = ByteArray(buffer.data.remaining()).also(buffer.data::get)
            val msg = runCatching { JSONObject(String(bytes)) }.getOrNull() ?: return
            onMain { if (!closed) onControl(msg) }
        }
    })

    private val statsTick = object : Runnable {
        override fun run() {
            if (closed) return
            pc.getStats { report -> onMain { if (!closed) read(report) } }
            mainHandler.postDelayed(this, 2000)
        }
    }

    private fun startStats() { mainHandler.postDelayed(statsTick, 2000) }

    private fun read(report: RTCStatsReport) {
        val all = report.statsMap
        val pairId = all.values.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId") ?: return
        val pair = all[pairId]?.members ?: return
        fun type(side: String) = all[pair[side]]?.members?.get("candidateType")
        fun long(k: String) = (pair[k] as? Number)?.toLong() ?: 0L
        val mine = type("localCandidateId") == "relay"
        val total = long("bytesSent") + long("bytesReceived")
        // Each phone reports only the traffic of its own relay, so nothing is counted twice.
        if (total < countedBytes) countedBytes = 0
        if (mine) unsentBytes += total - countedBytes
        countedBytes = total
        if (++ticks % 15 == 0) reportUsage()
        val fps = all.values.firstOrNull { it.type == "inbound-rtp" }?.members?.get("framesPerSecond") as? Number
        val rtt = ((pair["currentRoundTripTime"] as? Number)?.toDouble() ?: 0.0) * 1000
        onStats(LinkStats(rtt.toInt(), mine || type("remoteCandidateId") == "relay", fps?.toInt() ?: 0, (pair["availableOutgoingBitrate"] as? Number)?.toInt() ?: 0))
    }

    private fun reportUsage() {
        if (unsentBytes > 0) signal.send(json("usage", "bytes" to unsentBytes))
        unsentBytes = 0
    }

    fun close() {
        if (closed) return
        reportUsage()
        closed = true
        mainHandler.removeCallbacks(statsTick)
        mainHandler.removeCallbacks(restartCheck)
        mainHandler.removeCallbacks(showLost)
        channel?.unregisterObserver()
        channel?.dispose()
        pc.dispose()
    }

    private fun sdp(ok: (SessionDescription?) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription) = onMain { if (!closed) ok(d) }
        override fun onSetSuccess() = onMain { if (!closed) ok(null) }
        override fun onCreateFailure(e: String?) = fail(e)
        override fun onSetFailure(e: String?) = fail(e)
        private fun fail(e: String?) = onMain {
            making = false
            android.util.Log.w("NexAssist", "SDP: $e")
            if (!closed) mainHandler.postDelayed(restartCheck, 3000)
        }
    }

    private inner class Observer : PeerConnection.Observer {
        override fun onIceCandidate(c: IceCandidate) =
            signal.send(json("ice", "mid" to c.sdpMid, "line" to c.sdpMLineIndex, "c" to c.sdp))

        override fun onConnectionChange(s: PeerConnection.PeerConnectionState) = onMain {
            if (closed) return@onMain
            when (s) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    connected = true
                    mainHandler.removeCallbacks(restartCheck)
                    mainHandler.removeCallbacks(showLost)
                    onConnected(true)
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> {
                    connected = false
                    // Short gaps often heal without help, so don't interrupt the helper for them.
                    mainHandler.postDelayed(showLost, 1500)
                    mainHandler.removeCallbacks(restartCheck)
                    mainHandler.postDelayed(restartCheck, 2500)
                }
                PeerConnection.PeerConnectionState.FAILED -> {
                    connected = false
                    onConnected(false)
                    restart()
                }
                else -> {}
            }
        }

        override fun onDataChannel(ch: DataChannel) = onMain {
            if (closed) return@onMain
            channel = ch
            listen(ch)
            if (ch.state() == DataChannel.State.OPEN) onControl(JSONObject().put("a", "open"))
        }

        override fun onTrack(t: RtpTransceiver) {
            (t.receiver.track() as? VideoTrack)?.let { onMain { if (!closed) onVideo(it) } }
        }

        override fun onSignalingChange(s: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
        override fun onIceConnectionReceivingChange(b: Boolean) {}
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
        override fun onSelectedCandidatePairChanged(e: CandidatePairChangeEvent) {}
        override fun onAddStream(s: MediaStream) {}
        override fun onRemoveStream(s: MediaStream) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {}
    }

    private fun parseIce(a: JSONArray) = (0 until a.length()).mapNotNull { i ->
        val o = a.getJSONObject(i)
        val urls = when (val u = o.get("urls")) {
            is JSONArray -> (0 until u.length()).map(u::getString)
            else -> listOf(u.toString())
        }.filterNot { it.contains(":53?") || it.endsWith(":53") } // often blocked, and only slows connecting
        if (urls.isEmpty()) null
        else PeerConnection.IceServer.builder(urls)
            .setUsername(o.optString("username"))
            .setPassword(o.optString("credential"))
            .createIceServer()
    }
}
