package com.nexassist.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteadyFramesTest {
    @Test fun `last picture repeats quickly after a change, then slowly`() {
        val ms = 1_000_000L
        assertFalse(SteadyFrames.repeatDue(now = 30 * ms, changedAt = 0, sentAt = 0))
        assertTrue(SteadyFrames.repeatDue(now = 45 * ms, changedAt = 0, sentAt = 0))
        assertFalse(SteadyFrames.repeatDue(now = 1045 * ms, changedAt = 0, sentAt = 1000 * ms))
        assertTrue(SteadyFrames.repeatDue(now = 1205 * ms, changedAt = 0, sentAt = 1000 * ms))
    }
}
