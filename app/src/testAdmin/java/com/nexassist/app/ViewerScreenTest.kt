package com.nexassist.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h760dp-xhdpi")
class ViewerScreenTest {
    private val live = ViewerState(ViewerPhase.Live, stats = LinkStats(13, false, 60))
    init { Viewer.state.value = live } // the screen closes itself when there is no session
    @get:Rule val ui = createAndroidComposeRule<ViewerActivity>()
    @After fun clean() { Viewer.state.value = ViewerState() }

    private fun shot(name: String) {
        ui.waitForIdle()
        val view = (ui.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().root as ViewRootForTest).view
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(picture)) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the helper has the control buttons`() {
        ui.onNodeWithText("13 ms, direct, 60 fps").assertIsDisplayed()
        for (k in listOf("Back", "Home", "Recents", "Apps", "UI", "Type", "Alerts")) ui.onNodeWithText(k).assertIsDisplayed().assertIsEnabled()
        shot("viewer")
        ui.onNodeWithText("End").performClick()
        ui.onNodeWithText("End this session?").assertIsDisplayed()
    }

    @Test fun `without control the keys are off`() {
        Viewer.state.value = live.copy(canControl = false)
        ui.onNodeWithText("View only. Ask them to turn on remote control in NexAssist.").assertIsDisplayed()
        ui.onNodeWithText("Home").assertIsNotEnabled()
        ui.onNodeWithText("Apps").assertIsNotEnabled()
    }
}
