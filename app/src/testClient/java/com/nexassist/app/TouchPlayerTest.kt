package com.nexassist.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.os.Handler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccessibilityService

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [TouchPlayerTest.Screen::class])
class TouchPlayerTest {
    /** Records strokes and lets the test decide when Android finishes each one. */
    @Implements(AccessibilityService::class)
    class Screen : ShadowAccessibilityService() {
        @Implementation
        override fun dispatchGesture(g: GestureDescription, cb: AccessibilityService.GestureResultCallback?, h: Handler?): Boolean {
            strokes += g.getStroke(0)
            finish = { ok -> if (ok) cb!!.onCompleted(g) else cb!!.onCancelled(g) }
            return true
        }
        companion object {
            val strokes = ArrayList<StrokeDescription>()
            var finish: (Boolean) -> Unit = {}
        }
    }

    private val strokes get() = Screen.strokes
    private val player by lazy { strokes.clear(); TouchPlayer(Robolectric.buildService(ControlService::class.java).get()) }

    private fun point(s: StrokeDescription, atEnd: Boolean): FloatArray {
        val a = s.path.approximate(0.5f)
        return if (atEnd) a.copyOfRange(a.size - 2, a.size) else a.copyOfRange(1, 3)
    }

    @Test fun `tap is one down and one lift at the same place`() {
        player.add("d", 100.4f, 200.6f)
        player.add("u", 100.4f, 200.6f)
        assertEquals(1, strokes.size)
        assertTrue(strokes[0].willContinue())
        Screen.finish(true)
        assertEquals(2, strokes.size)
        assertFalse(strokes[1].willContinue())
        assertArrayEquals(floatArrayOf(100f, 201f), point(strokes[1], false), 0f)
        Screen.finish(true)
        assertEquals(2, strokes.size)
    }

    @Test fun `swipe follows the finger as one unbroken stroke`() {
        player.add("d", 500f, 1500f)
        for (y in 1450 downTo 900 step 50) {
            player.add("m", 500f, y.toFloat())
            if (y % 100 == 0) Screen.finish(true)
        }
        player.add("u", 500f, 880f)
        Screen.finish(true)
        assertTrue(strokes.size > 3)
        strokes.zipWithNext { a, b -> assertArrayEquals(point(a, true), point(b, false), 0f) }
        assertTrue(strokes.dropLast(1).all { it.willContinue() })
        assertFalse(strokes.last().willContinue())
        assertArrayEquals(floatArrayOf(500f, 880f), point(strokes.last(), true), 0f)
    }

    @Test fun `next tap works after the owner's touch cancels a swipe`() {
        player.add("d", 10f, 10f)
        player.add("m", 60f, 60f)
        Screen.finish(false)
        player.add("u", 60f, 60f)
        assertEquals(1, strokes.size)
        player.add("d", 300f, 300f)
        assertEquals(2, strokes.size)
        assertArrayEquals(floatArrayOf(300f, 300f), point(strokes[1], false), 0f)
    }

    @Test fun `the helper's taps are told apart from the owner's`() {
        assertEquals(Long.MAX_VALUE, player.quietFor())
        player.add("d", 10f, 10f)
        assertEquals(0L, player.quietFor())
        player.add("u", 10f, 10f)
        Screen.finish(true)
        Screen.finish(true)
        assertTrue(player.quietFor() < 700)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
        assertTrue(player.quietFor() > 700)
    }

    @Test fun `lifting takes the helper's finger off the screen`() {
        player.add("d", 10f, 10f)
        player.lift()
        Screen.finish(true)
        assertFalse(strokes.last().willContinue())
    }
}
