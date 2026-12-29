package com.nexassist.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

enum class TalkPhase { Off, Calling, Ringing, On }

data class TalkState(
    val phase: TalkPhase = TalkPhase.Off,
    /** The other phone's version can talk too. */
    val possible: Boolean = false,
    val muted: Boolean = false,
    val loud: Boolean = true,
    /** This phone has no microphone permission, so the person can only listen. */
    val listenOnly: Boolean = false,
    val theirMic: Boolean = true,
    /** Another app, usually a phone call, has taken the microphone. */
    val micTaken: Boolean = false,
    val since: Long = 0,
    val notice: String? = null,
)

/** The sound side of a call, separate from its rules so those can be tested. */
interface Voice {
    val allowed: Boolean
    fun ring(on: Boolean)
    fun start()
    fun mic(on: Boolean)
    fun loud(on: Boolean)
    fun stop()
}

/**
 * A voice call inside a session. Either person can call, and the other one has to answer:
 * nobody's microphone opens until they tap Call or Answer themselves.
 */
object Talk {
    val state = MutableStateFlow(TalkState())
    private var send: (JSONObject) -> Unit = {}
    private var voice: Voice? = null
    private val timeout = Runnable { finish("No answer. Try again in a moment.", tell = true) }
    const val RING_MS = 45_000L

    fun attach(voice: Voice, send: (JSONObject) -> Unit) {
        detach()
        this.voice = voice
        this.send = send
    }

    fun detach() {
        finish(null, tell = false)
        voice = null
        send = {}
        state.value = TalkState()
    }

    fun possible() = update { copy(possible = true) }

    fun call() {
        if (state.value.phase != TalkPhase.Off || !state.value.possible) return
        update { copy(phase = TalkPhase.Calling, notice = null) }
        tell("ring")
        expire()
    }

    fun answer() {
        if (state.value.phase != TalkPhase.Ringing) return
        tell("answer")
        begin()
    }

    fun hangUp() = finish(null, tell = true)

    fun mute(on: Boolean) {
        if (state.value.phase != TalkPhase.On) return
        update { copy(muted = on) }
        openMic()
    }

    fun loud(on: Boolean) { voice?.loud(on) }

    /** The person has just allowed the microphone in the middle of a call. */
    fun micAllowed() { if (state.value.phase == TalkPhase.On) openMic() }

    fun clearNotice() = update { copy(notice = null) }
    internal fun route(loud: Boolean) = update { copy(loud = loud) }
    internal fun micTaken(on: Boolean) = update { copy(micTaken = on) }

    fun onMessage(m: JSONObject) {
        val phase = state.value.phase
        when (m.optString("s")) {
            "ring" -> when (phase) {
                TalkPhase.Off -> {
                    update { copy(phase = TalkPhase.Ringing, notice = null) }
                    voice?.ring(true)
                    expire()
                }
                // Both tapped Call at the same moment, so both already agreed.
                TalkPhase.Calling -> { tell("answer"); begin() }
                else -> {}
            }
            "answer" -> if (phase == TalkPhase.Calling) begin()
            "end" -> finish(if (phase == TalkPhase.Calling) "They didn't answer." else null, tell = false)
            "mic" -> update { copy(theirMic = m.optBoolean("on")) }
        }
    }

    private fun begin() {
        mainHandler.removeCallbacks(timeout)
        voice?.ring(false)
        voice?.start()
        update { copy(phase = TalkPhase.On, muted = false, theirMic = true, since = SystemClock.elapsedRealtime()) }
        openMic()
    }

    private fun openMic() {
        val v = voice ?: return
        val on = v.allowed && !state.value.muted
        v.mic(on)
        update { copy(listenOnly = !v.allowed) }
        send(JSONObject().put("a", "talk").put("s", "mic").put("on", on))
    }

    private fun finish(notice: String?, tell: Boolean) {
        val phase = state.value.phase
        if (phase == TalkPhase.Off) return
        mainHandler.removeCallbacks(timeout)
        voice?.ring(false)
        if (phase == TalkPhase.On) voice?.stop()
        if (tell) tell("end")
        update { TalkState(possible = possible, notice = notice.takeIf { phase != TalkPhase.Ringing }) }
    }

    private fun expire() {
        mainHandler.removeCallbacks(timeout)
        mainHandler.postDelayed(timeout, RING_MS)
    }

    private fun tell(s: String) = send(JSONObject().put("a", "talk").put("s", s))
    private inline fun update(f: TalkState.() -> TalkState) { state.value = state.value.f() }
}

fun Context.micAllowed() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** Plays and records a call on this phone: on the loudspeaker, or on a headset when one is connected. */
class PhoneVoice(private val c: Context, private val peer: Peer) : Voice {
    private val am = c.getSystemService(AudioManager::class.java)
    private var ringtone: Ringtone? = null
    private var on = false
    private var loud = true
    private var headset: AudioDeviceInfo? = null

    override val allowed get() = c.micAllowed()

    // Loading a ringtone can take a moment, and the screen shouldn't wait for it.
    override fun ring(on: Boolean) = ringer.execute {
        runCatching { ringtone?.stop() }
        ringtone = null
        if (on) runCatching {
            ringtone = RingtoneManager.getRingtone(c, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        }
    }

    override fun start() {
        if (on) return
        on = true
        am.requestAudioFocus(focus)
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        headset = null
        loud = true
        am.registerAudioDeviceCallback(devices, mainHandler) // reports what is connected right away
        route()
        if (Build.VERSION.SDK_INT >= 29) am.registerAudioRecordingCallback(recordings, mainHandler)
        peer.sound(true)
    }

    override fun mic(on: Boolean) = peer.mic(on)

    override fun loud(on: Boolean) { loud = on; route() }

    override fun stop() {
        if (!on) return
        on = false
        peer.mic(false)
        peer.sound(false)
        am.unregisterAudioDeviceCallback(devices)
        if (Build.VERSION.SDK_INT >= 29) am.unregisterAudioRecordingCallback(recordings)
        if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
        else @Suppress("DEPRECATION") {
            am.isBluetoothScoOn = false
            am.stopBluetoothSco()
            am.isSpeakerphoneOn = false
        }
        am.mode = AudioManager.MODE_NORMAL
        am.abandonAudioFocusRequest(focus)
    }

    private fun find(): AudioDeviceInfo? {
        val all = if (Build.VERSION.SDK_INT >= 31) am.availableCommunicationDevices else am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        return HEADSETS.firstNotNullOfOrNull { t -> all.firstOrNull { it.type == t } }
    }

    private fun changed() {
        if (!on) return
        val now = find()
        if (now?.id == headset?.id) return
        headset = now
        loud = now == null
        route()
    }

    private fun route() {
        if (!on) return
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val all = am.availableCommunicationDevices
                fun kind(t: Int) = all.firstOrNull { it.type == t }
                val speaker = kind(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                val to = if (loud) speaker else headset ?: kind(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) ?: speaker
                if (to != null) am.setCommunicationDevice(to)
            } else @Suppress("DEPRECATION") {
                val bluetooth = !loud && headset?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                if (bluetooth) am.startBluetoothSco() else am.stopBluetoothSco()
                am.isBluetoothScoOn = bluetooth
                am.isSpeakerphoneOn = loud
            }
        }
        Talk.route(loud)
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = changed()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = changed()
    }

    // Android gives the microphone to one call at a time and feeds silence to the other.
    private val recordings by lazy {
        object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(all: MutableList<AudioRecordingConfiguration>?) {
                if (Build.VERSION.SDK_INT < 29 || !on) return
                Talk.micTaken(all.orEmpty().any { it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION && it.isClientSilenced })
            }
        }
    }

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        ).build()

    private companion object {
        val ringer: ExecutorService = Executors.newSingleThreadExecutor()
        val HEADSETS = listOf(
            26, // TYPE_BLE_HEADSET, Android 12 and later
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        )
    }
}
