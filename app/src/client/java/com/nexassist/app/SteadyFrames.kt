package com.nexassist.app

import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame

/**
 * Android only delivers a picture when the screen changes. Video chips and buffers tend to hold on to
 * the last picture until another one follows, so the final state after a tap would show up seconds late.
 * This repeats the last picture: quickly right after a change, then slowly to keep the connection warm.
 */
class SteadyFrames(private val out: CapturerObserver, private val textures: SurfaceTextureHelper) : CapturerObserver {
    @Volatile var paused = false
    private var lastStamp = -1L
    private var changedAt = 0L
    private var sentAt = 0L
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (lastStamp >= 0 && !paused && repeatDue(System.nanoTime(), changedAt, sentAt)) textures.forceFrame()
            textures.handler.postDelayed(this, 16)
        }
    }

    override fun onCapturerStarted(ok: Boolean) {
        out.onCapturerStarted(ok)
        textures.handler.post { if (!running) { running = ok; tick.run() } }
    }

    override fun onCapturerStopped() {
        running = false
        textures.handler.removeCallbacks(tick)
        out.onCapturerStopped()
    }

    override fun onFrameCaptured(frame: VideoFrame) {
        val now = System.nanoTime()
        if (frame.timestampNs != lastStamp) {
            lastStamp = frame.timestampNs
            changedAt = now
        }
        sentAt = now
        // A repeated picture keeps its old time and would be dropped, so every picture gets the current time.
        out.onFrameCaptured(VideoFrame(frame.buffer, frame.rotation, now))
    }

    companion object {
        private const val MS = 1_000_000L
        fun repeatDue(now: Long, changedAt: Long, sentAt: Long): Boolean {
            val gap = now - sentAt
            return gap > 200 * MS || (gap > 40 * MS && now - changedAt < 700 * MS)
        }
    }
}
