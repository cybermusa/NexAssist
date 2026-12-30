package com.nexassist.app

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TalkTest {
    private class FakeVoice : Voice {
        override var allowed = true
        var ringing = false
        var on = false
        var mic = false
        override fun ring(on: Boolean) { ringing = on }
        override fun start() { on = true }
        override fun mic(on: Boolean) { mic = on }
        override fun loud(on: Boolean) = Talk.route(on)
        override fun stop() { on = false; mic = false }
    }

    private val voice = FakeVoice()
    private val sent = ArrayList<String>()
    private fun hear(s: String) = Talk.onMessage(JSONObject().put("s", s))
    private val phase get() = Talk.state.value.phase

    @Before fun begin() {
        Talk.attach(voice) { sent.add(it.getString("s") + if (it.has("on")) it.getBoolean("on") else "") }
        Talk.possible()
    }

    @After fun clean() = Talk.detach()

    @Test fun `an incoming call opens nothing until it is answered`() {
        hear("ring")
        assertEquals(TalkPhase.Ringing, phase)
        assertTrue(voice.ringing)
        assertFalse(voice.on || voice.mic)
        Talk.answer()
        assertTrue(voice.on && voice.mic && !voice.ringing)
        assertEquals(listOf("answer", "mictrue"), sent)
    }

    @Test fun `declining, hanging up and muting`() {
        hear("ring")
        Talk.hangUp()
        assertEquals(TalkPhase.Off, phase)
        assertEquals(listOf("end"), sent)
        assertFalse(voice.on || voice.mic || voice.ringing)
        Talk.call()
        assertFalse(voice.on || voice.mic)
        hear("answer")
        assertTrue(voice.mic)
        Talk.mute(true)
        assertFalse(voice.mic)
        assertEquals("micfalse", sent.last())
        Talk.mute(false)
        assertTrue(voice.mic)
        hear("end")
        assertFalse(voice.on || voice.mic)
        assertEquals(TalkPhase.Off, phase)
    }

    @Test fun `an answer nobody asked for is ignored`() {
        hear("answer")
        assertEquals(TalkPhase.Off, phase)
        assertFalse(voice.on || voice.mic)
    }

    @Test fun `both calling at once connects`() {
        Talk.call()
        hear("ring")
        assertEquals(TalkPhase.On, phase)
        hear("answer")
        assertEquals(TalkPhase.On, phase)
    }

    @Test fun `without permission the person listens, and speaks once they allow it`() {
        voice.allowed = false
        hear("ring")
        Talk.answer()
        assertTrue(voice.on && Talk.state.value.listenOnly && !voice.mic)
        voice.allowed = true
        Talk.micAllowed()
        assertTrue(voice.mic && !Talk.state.value.listenOnly)
    }

    @Test fun `ringing ends by itself, and ending the session ends the call`() {
        Talk.call()
        ShadowLooper.idleMainLooper(Talk.RING_MS + 1, TimeUnit.MILLISECONDS)
        assertEquals(TalkPhase.Off, phase)
        assertEquals("end", sent.last())
        Talk.call()
        hear("answer")
        Talk.detach()
        assertFalse(voice.on || voice.mic)
        assertFalse(Talk.state.value.possible)
    }

    @Test fun `older versions can't be called`() {
        Talk.attach(voice) { sent.add("x") }
        Talk.call()
        assertEquals(TalkPhase.Off, phase)
        assertTrue(sent.isEmpty())
    }

    @Test fun `call length`() {
        assertEquals("0:05", clock(5_900))
        assertEquals("12:34", clock(754_000))
        assertEquals("1:01:01", clock(3_661_000))
    }

    @Test fun `the sound library still has the parts needed to retry the microphone`() {
        assertEquals(java.util.concurrent.atomic.AtomicBoolean::class.java, Rtc.inputField("nativeCalledInitRecording").type)
        assertEquals("android.media.AudioRecord", Rtc.inputField("audioRecord").type.name)
    }
}
