package com.nexassist.app

import kotlin.math.abs
import kotlin.math.hypot

/** Which part of their screen fills the view: [scale] times larger, moved by [x] and [y] pixels. */
class Zoom {
    var scale = 1f
        private set
    var x = 0f
        private set
    var y = 0f
        private set
    private var w = 1f
    private var h = 1f
    var onChange: (Zoom) -> Unit = {}
        set(f) { field = f; f(this) }
    internal var onScale: (Float) -> Unit = {}

    fun size(w: Float, h: Float) { if (w == this.w && h == this.h) return; this.w = w.coerceAtLeast(1f); this.h = h.coerceAtLeast(1f); reset() }
    fun reset() = set(1f, 0f, 0f)

    /** Moves and grows the picture so the spot under the fingers stays under them. */
    fun pinch(fromX: Float, fromY: Float, toX: Float, toY: Float, by: Float) {
        val next = (scale * by).coerceIn(1f, MAX)
        set(next, toX - (fromX - x) / scale * next, toY - (fromY - y) / scale * next)
    }

    /** Almost back to normal means normal. */
    fun settle() { if (scale < 1.08f) reset() }

    /** Whether a point is on the picture rather than beside it. */
    fun covers(px: Float, py: Float) = px in x..x + w * scale && py in y..y + h * scale

    /** Where a point in the view is on their screen, from 0 to 1. */
    fun toPicture(px: Float, py: Float) = ((px - x) / scale / w).coerceIn(0f, 1f) to ((py - y) / scale / h).coerceIn(0f, 1f)

    private fun set(s: Float, nx: Float, ny: Float) {
        scale = s
        x = nx.coerceIn(w - w * s, 0f)
        y = ny.coerceIn(h - h * s, 0f)
        onChange(this)
        onScale(s)
    }

    companion object { const val MAX = 5f }
}

/**
 * One finger controls their phone, two fingers zoom and move the picture. The first finger of a pinch
 * lands a moment before the second, so a touch waits [HOLD_MS] before it counts. A tap loses nothing by
 * that, because phones act on a tap when the finger lifts.
 */
class Fingers(
    private val send: (kind: String, x: Float, y: Float) -> Unit,
    private val later: (Long, Runnable) -> Unit,
    private val never: (Runnable) -> Unit,
    onScale: (Float) -> Unit,
) {
    val zoom = Zoom().also { it.onScale = onScale }
    private enum class Mode { None, Waiting, Touching, Pinching }
    private var mode = Mode.None
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var sentAt = 0L
    private var moved = false
    private var pair: List<Pair<Float, Float>> = emptyList()
    private val begin = Runnable { if (mode == Mode.Waiting) begin() }

    constructor(send: (String, Float, Float) -> Unit, onScale: (Float) -> Unit) :
        this(send, { ms, r -> mainHandler.postDelayed(r, ms) }, { mainHandler.removeCallbacks(it) }, onScale)

    fun down(x: Float, y: Float, time: Long) {
        mode = Mode.Waiting
        startX = x; startY = y; lastX = x; lastY = y
        sentAt = time
        moved = false
        later(HOLD_MS, begin)
    }

    private fun begin() {
        never(begin)
        mode = Mode.Touching
        point("d", startX, startY)
    }

    /** A finger was added or lifted while others stay down. */
    fun count(at: List<Pair<Float, Float>>) {
        if (at.size < 2) { pair = emptyList(); return }
        when (mode) {
            Mode.Waiting -> never(begin)
            Mode.Touching -> {
                // Already touching their phone. Slide off before lifting, so it doesn't count as a tap.
                if (!moved) point("m", lastX, lastY + 60 * zoom.scale)
                point("u", lastX, if (moved) lastY else lastY + 60 * zoom.scale)
            }
            else -> {}
        }
        mode = Mode.Pinching
        pair = at.take(2)
    }

    fun move(at: List<Pair<Float, Float>>, time: Long) {
        if (mode == Mode.Pinching) {
            if (at.size < 2 || pair.size < 2) return // the last finger of a pinch does nothing
            val now = at.take(2)
            zoom.pinch(mid(pair) { it.first }, mid(pair) { it.second }, mid(now) { it.first }, mid(now) { it.second }, gap(now) / gap(pair))
            pair = now
            return
        }
        val (x, y) = at.firstOrNull() ?: return
        lastX = x; lastY = y
        if (hypot(x - startX, y - startY) > SLOP) moved = true
        if (mode == Mode.Waiting && moved) begin()
        // 60 to 90 points a second, depending on the screen, feels live without flooding a weak network.
        if (mode == Mode.Touching && time - sentAt >= 10) { sentAt = time; point("m", x, y) }
    }

    fun up(x: Float, y: Float) {
        if (mode == Mode.Waiting) begin()
        if (mode == Mode.Touching) point("u", x, y)
        if (mode == Mode.Pinching) zoom.settle()
        mode = Mode.None
        pair = emptyList()
    }

    private fun point(kind: String, x: Float, y: Float) = zoom.toPicture(x, y).let { (a, b) -> send(kind, a, b) }
    private fun mid(p: List<Pair<Float, Float>>, f: (Pair<Float, Float>) -> Float) = (f(p[0]) + f(p[1])) / 2
    private fun gap(p: List<Pair<Float, Float>>) = hypot(abs(p[0].first - p[1].first), abs(p[0].second - p[1].second)).coerceAtLeast(20f)

    companion object {
        const val HOLD_MS = 40L
        const val SLOP = 24f
    }
}
