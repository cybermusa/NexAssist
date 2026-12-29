package com.nexassist.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FingersTest {
    private val sent = ArrayList<Triple<String, Float, Float>>()
    private var waiting: Runnable? = null
    private var scale = 1f
    private val f = Fingers({ k, x, y -> sent.add(Triple(k, x, y)) }, { _, r -> waiting = r }, { waiting = null }, { scale = it })
        .also { it.zoom.size(1000f, 2000f) }
    private fun kinds() = sent.joinToString("") { it.first }
    private fun hold() { waiting?.run() }

    private fun pinch(fromGap: Float, toGap: Float, x: Float = 500f, y: Float = 1000f) {
        f.down(x - fromGap / 2, y, 0)
        f.count(listOf(x - fromGap / 2 to y, x + fromGap / 2 to y))
        f.move(listOf(x - toGap / 2 to y, x + toGap / 2 to y), 20)
        f.count(listOf(x - toGap / 2 to y))
        f.up(x - toGap / 2, y)
    }

    @Test fun `a quick tap arrives as soon as the finger lifts`() {
        f.down(250f, 500f, 0)
        assertEquals("", kinds())
        f.up(250f, 500f)
        assertEquals("du", kinds())
        assertEquals(Triple("d", .25f, .25f), sent[0])
    }

    @Test fun `a drag starts at once and keeps its starting point`() {
        f.down(500f, 1000f, 0)
        f.move(listOf(500f to 940f), 12)
        assertEquals("dm", kinds())
        assertEquals(.5f, sent[0].third, 0f)
        f.up(500f, 600f)
        assertEquals("dmu", kinds())
    }

    @Test fun `a long press reaches them while the finger is still down`() {
        f.down(500f, 1000f, 0)
        hold()
        assertEquals("d", kinds())
    }

    @Test fun `a pinch zooms and never touches their phone`() {
        pinch(200f, 500f)
        assertEquals("", kinds())
        assertEquals(2.5f, scale, .001f)
        // The middle stays in the middle, and a tap lands on what is under the finger.
        assertEquals(.5f to .5f, f.zoom.toPicture(500f, 1000f))
        f.down(0f, 1000f, 100)
        f.up(0f, 1000f)
        assertEquals(.3f, sent[0].second, .001f)
    }

    @Test fun `two fingers move the zoomed picture, but not past its edge`() {
        pinch(200f, 400f)
        f.down(400f, 1000f, 0)
        f.count(listOf(400f to 1000f, 600f to 1000f))
        f.move(listOf(5400f to 1000f, 5600f to 1000f), 20)
        assertEquals(0f, f.zoom.toPicture(0f, 1000f).first, 0f)
        assertEquals(2f, scale, .001f)
        assertEquals("", kinds())
    }

    @Test fun `a late second finger slides off instead of tapping`() {
        f.down(500f, 1000f, 0)
        hold()
        f.count(listOf(500f to 1000f, 700f to 1000f))
        assertEquals("dmu", kinds())
        assertTrue(sent.last().third > sent.first().third)
    }

    @Test fun `limits and return to normal`() {
        pinch(100f, 900f); pinch(100f, 900f)
        assertEquals(Zoom.MAX, scale, 0f)
        pinch(900f, 100f)
        assertEquals(1f, scale, 0f)
        assertEquals(0f, f.zoom.x, 0f)
        f.zoom.size(500f, 900f)
        assertEquals(1f, scale, 0f)
    }
}
