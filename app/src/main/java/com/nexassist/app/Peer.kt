package com.nexassist.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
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
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

object Rtc {
    val egl: EglBase by lazy { EglBase.create() }
    private var made: PeerConnectionFactory? = null
    private var sound: JavaAudioDeviceModule? = null

    // Built for remote control rather than films: show each picture the moment it arrives instead of
    // buffering for smoothness, and don't let pictures queue up on the sending phone.
    private const val LOW_DELAY =
        "WebRTC-ForceSendPlayoutDelay/min_ms:0,max_ms:0/WebRTC-Video-Pacing/factor:2.5,max_delay:300ms/"

    fun factory(c: Context): PeerConnectionFactory = made ?: run {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(c.applicationContext).setFieldTrials(LOW_DELAY).createInitializationOptions()
        )
        // The phone's own echo canceller, so two loudspeakers next to two microphones don't whistle.
        val sound = JavaAudioDeviceModule.builder(c.applicationContext)
            .setUseHardwareAcousticEchoCanceler(JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported())
            .setUseHardwareNoiseSuppressor(JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported())
            .createAudioDeviceModule()
            .also { this.sound = it }
        PeerConnectionFactory.builder()
            .setAudioDeviceModule(sound)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, false))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
            .also { made = it }
    }

    /**
     * WebRTC prepares the microphone as soon as the phones connect. If the person hasn't allowed it yet that fails,
     * and WebRTC then refuses every later try ("InitRecording called twice"), so nobody would ever hear them.
     * This lets it try again. It does nothing when the microphone is ready.
     */
    fun retryMicrophone() {
        val module = sound ?: return
        runCatching {
            val input = JavaAudioDeviceModule::class.java.getField("audioInput").get(module)
            if (inputField("audioRecord").get(input) == null) (inputField("nativeCalledInitRecording").get(input) as AtomicBoolean).set(false)
        }.onFailure { android.util.Log.e("NexAssist", "The microphone can't be tried again", it) }
    }

    /** WebRTC has no public way to do this, so a test checks that these names still exist. */
    internal fun inputField(name: String) = Class.forName("org.webrtc.audio.WebRtcAudioRecord").getDeclaredField(name).apply { isAccessible = true }
}

data class LinkStats(val rttMs: Int, val relayed: Boolean, val fps: Int, val sendBps: Int = 0)

/** One direct phone-to-phone connection: screen video one way; voice, files and control messages both ways. */
class Peer(
    context: Context,
    ice: JSONArray,
    private val host: Boolean,
    private val signal: Signal,
    private val onControl: (JSONObject) -> Unit,
    private val onVideo: (VideoTrack) -> Unit = {},
    private val onConnected: (Boolean) -> Unit,
    private val onStats: (LinkStats) -> Unit = {},
    private val onFile: (bytes: ByteArray, binary: Boolean) -> Unit = { _, _ -> },
) : FileWire {
    private val factory = Rtc.factory(context)
    private var channel: DataChannel? = null
    @Volatile private var closed = false
    private var hasRemote = false
    private var making = false
    private val early = ArrayList<IceCandidate>()
    var sender: RtpSender? = null
        private set
    private var voice: RtpTransceiver? = null
    private var micSource: AudioSource? = null
    private var mic: AudioTrack? = null
    private var files: DataChannel? = null
    private val filesLock = Any()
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

    // Silent, and with the microphone shut, until a call is answered. A voice line without a track
    // would open the microphone by itself as soon as the phones connect.
    init { pc.setAudioPlayout(false); pc.setAudioRecording(false) }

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
        // The voice line is there from the start but carries nothing, so answering a call is instant.
        voice = pc.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
        ).also { carry(it.sender, false) }
        pc.setBitrate(null, Picture.START_BPS, Picture.MAX_BPS)
        offer(false)
        startStats()
    }

    fun startAsViewer() = startStats()

    /** Turns the sound of a call on or off. */
    fun sound(on: Boolean) { if (!closed) pc.setAudioPlayout(on) }

    /** The microphone is open only while this is on. */
    fun mic(on: Boolean) {
        val sender = voice?.sender ?: return
        if (closed) return
        if (!on) {
            carry(sender, false)
            sender.setTrack(null, false)
            pc.setAudioRecording(false)
            return
        }
        val track = mic ?: run {
            val wanted = MediaConstraints().apply {
                for (k in listOf("googEchoCancellation", "googNoiseSuppression", "googAutoGainControl", "googHighpassFilter"))
                    mandatory.add(MediaConstraints.KeyValuePair(k, "true"))
            }
            val source = factory.createAudioSource(wanted).also { micSource = it }
            factory.createAudioTrack("voice", source).also { mic = it }
        }
        Rtc.retryMicrophone()
        pc.setAudioRecording(true)
        sender.setTrack(track, false)
        carry(sender, true)
    }

    /** Whether the voice line sends anything. Stopping it is what makes WebRTC let go of the microphone. */
    private fun carry(sender: RtpSender, on: Boolean) {
        val p = sender.parameters
        p.encodings.forEach { it.active = on; it.maxBitrateBps = 40_000; it.networkPriority = org.webrtc.Priority.HIGH }
        if (!sender.setParameters(p)) android.util.Log.w("NexAssist", "Voice line not set to $on")
    }

    /** Only once the other phone says it knows about files: older versions would mix this up with the control channel. */
    fun openFiles() {
        if (closed || !host || files != null) return
        listenFiles(pc.createDataChannel("files", DataChannel.Init()))
    }

    private fun listenFiles(ch: DataChannel) {
        synchronized(filesLock) { files = ch }
        ch.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) {}
            override fun onStateChange() {}
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining()).also(buffer.data::get)
                if (!closed) onFile(bytes, buffer.binary)
            }
        })
    }

    override fun send(bytes: ByteArray, binary: Boolean): Boolean = synchronized(filesLock) {
        val ch = files ?: return false
        !closed && ch.state() == DataChannel.State.OPEN && ch.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), binary))
    }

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
                if (voice == null) voice = pc.transceivers.firstOrNull { it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO }
                    ?.also { it.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV; carry(it.sender, false) }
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
        val fps = all.values.firstOrNull { it.type == "inbound-rtp" && it.members["kind"] == "video" }?.members?.get("framesPerSecond") as? Number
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
        synchronized(filesLock) {
            files?.let { it.unregisterObserver(); it.dispose() }
            files = null
        }
        pc.dispose()
        mic?.dispose()
        micSource?.dispose()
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
            if (ch.label() == "files") return@onMain listenFiles(ch)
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
