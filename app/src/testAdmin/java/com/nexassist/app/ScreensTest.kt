package com.nexassist.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Walks through every screen and saves a picture of each in app/build/screens with names starting with admin. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h760dp-xhdpi")
class ScreensTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @After fun clean() {
        Viewer.state.value = ViewerState()
        Prefs.operatorKey = ""
        Prefs.operatorName = ""
        Updater.state.value = UpdateState.None
    }

    private fun shot(name: String, dialog: Boolean = false) {
        ui.waitForIdle()
        val node = if (dialog) ui.onNode(isDialog()) else ui.onAllNodes(isRoot()).onFirst()
        val view = (node.fetchSemanticsNode().root as ViewRootForTest).view
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(picture)) }
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the profile comes first, then the code`() {
        ui.onNodeWithText("NexAssist Admin").assertIsDisplayed()
        ui.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        ui.onNodeWithText("Your name").performTextInput("Musa")
        ui.onNodeWithText("Operator key").performTextInput("a-long-private-key")
        shot("admin-profile")
        ui.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        ui.onNodeWithText("Connect").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Six digit code").performTextInput("48x29")
        shot("admin-home")
        ui.onNodeWithContentDescription("Six digit code").performTextInput("15")
        ui.onNodeWithText("Connect").assertIsEnabled()
        ui.onNodeWithText("Settings").performClick()
        shot("admin-settings")
        ui.onNodeWithText("Operator profile").performClick()
        ui.onNodeWithText("Save").performScrollTo().assertIsEnabled()
        ui.onNodeWithContentDescription("Back").performClick()
        Updater.state.value = UpdateState.Available(Release(99, "9.0", "Notes", "https://x", "0"))
        ui.onNodeWithText("Download and install").assertIsDisplayed()
        shot("admin-update")
    }
}
