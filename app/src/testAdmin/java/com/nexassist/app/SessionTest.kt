package com.nexassist.app

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionTest {
    @After fun clean() { Viewer.state.value = ViewerState() }

    @Test fun `losing only the server does not interrupt a live session`() {
        Viewer.state.value = ViewerState(ViewerPhase.Live, linkUp = true)
        Viewer.onSignal(JSONObject().put("t", "peer_lost"))
        assertTrue(Viewer.state.value.linkUp)
        Viewer.onSignal(JSONObject().put("t", "peer_back"))
        assertTrue(Viewer.state.value.linkUp)
    }
}
