package com.nexassist.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    private fun show(s: ViewerState = live, aspect: Float = 1088f / 2400) = ui.runOnUiThread {
        ui.activity.setContent { NexTheme(dark = true) { SessionLayout(s, aspect) { m -> Box(m.testTag("picture").background(Color(0xFF3A6EA5))) } } }
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        val view = (ui.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().root as ViewRootForTest).view
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(picture)) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the picture fills the screen`() {
        show()
        val b = ui.onNodeWithTag("picture").getUnclippedBoundsInRoot()
        val root = ui.onAllNodes(isRoot()).onFirst().getUnclippedBoundsInRoot()
        assertEquals((root.bottom - root.top).value, (b.bottom - b.top).value, 1f)
        assertTrue((b.right - b.left) > (root.right - root.left) * 0.9f)
        shot("viewer")
    }

    @Test fun `a sideways phone still fits`() {
        show(aspect = 2400f / 1088)
        val b = ui.onNodeWithTag("picture").getUnclippedBoundsInRoot()
        assertEquals(360f, (b.right - b.left).value, 1f)
        assertEquals(360f * 1088 / 2400, (b.bottom - b.top).value, 1f)
    }

    @Test fun `controls open, stay for Back, and close after Home`() {
        show()
        ui.onNodeWithContentDescription("Controls").performClick()
        ui.onNodeWithText("13 ms, direct, 60 fps").assertIsDisplayed()
        shot("viewer-controls")
        ui.onNodeWithText("Back").assertIsEnabled().performClick()
        ui.onNodeWithText("Home").assertIsDisplayed().performClick()
        ui.onNodeWithText("Home").assertDoesNotExist()
        ui.onNodeWithContentDescription("Controls").performClick()
        ui.onNodeWithText("End session").performClick()
        ui.onNodeWithText("End this session?").assertIsDisplayed()
    }

    @Test fun `the button can be dragged but never leaves the screen`() {
        show()
        val button = ui.onNodeWithContentDescription("Controls", useUnmergedTree = true)
        val before = button.getUnclippedBoundsInRoot()
        button.performTouchInput { swipe(center, center.copy(x = center.x - 300f, y = center.y - 200f), 300) }
        ui.waitForIdle()
        val moved = button.getUnclippedBoundsInRoot()
        assertTrue(moved.left < before.left - 80.dp && moved.top < before.top - 50.dp)
        button.performTouchInput { swipe(center, center.copy(x = center.x - 3000f, y = center.y - 3000f), 300) }
        ui.waitForIdle()
        val corner = button.getUnclippedBoundsInRoot()
        assertTrue(corner.left >= 0.dp && corner.top >= 0.dp)
    }

    @Test fun `without control the keys are off`() {
        show(live.copy(canControl = false))
        ui.onNodeWithText("View only. Ask them to turn on remote control in NexAssist.").assertIsDisplayed()
        ui.onNodeWithContentDescription("Controls").performClick()
        ui.onNodeWithText("Home").assertIsNotEnabled()
        shot("viewer-only")
    }
}
