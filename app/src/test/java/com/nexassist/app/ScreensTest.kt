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

/** Walks through every screen and saves a picture of each in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h760dp-xhdpi")
class ScreensTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @After fun clean() {
        HostService.state.value = HostState()
        Viewer.state.value = ViewerState()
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

    @Test fun home() {
        shot("home")
        Updater.state.value = UpdateState.Available(Release(2, "1.1.0", "Faster connections and small fixes.", "https://x", "0"))
        ui.onNodeWithText("Download and install").assertIsDisplayed()
        shot("home-update")
        Updater.state.value = UpdateState.Downloading(Release(2, "1.1.0", "", "https://x", "0"), 42)
        ui.onNodeWithText("Downloading, 42%").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h760dp-night-xhdpi") fun homeDark() = shot("home-dark")

    @Test fun getHelp() {
        ui.onNodeWithText("Get help").performClick()
        shot("get-help")
        ui.onNodeWithText("Turn on remote control").performScrollTo().performClick()
        ui.onNodeWithText("Open Accessibility settings").assertIsDisplayed()
        shot("control-guide")
        ui.onNodeWithContentDescription("Back").performClick()
        HostService.state.value = HostState(HostPhase.Waiting, code = "482915")
        ui.onNodeWithText("482 915").assertIsDisplayed()
        shot("code")
        HostService.state.value = HostState(HostPhase.Requested, "482915", "Musa")
        ui.onNodeWithText("Let Musa help you?").assertIsDisplayed()
        shot("consent", dialog = true)
        HostService.state.value = HostState(HostPhase.Live, "482915", "Musa")
        ui.onNodeWithText("Stop session").performScrollTo().assertIsDisplayed()
        shot("live")
    }

    @Test @Config(qualifiers = "w360dp-h760dp-night-xhdpi") fun codeDark() {
        HostService.state.value = HostState(HostPhase.Requested, "482915", "Musa")
        ui.onNodeWithText("Let Musa help you?").assertIsDisplayed()
        shot("consent-dark", dialog = true)
        HostService.state.value = HostState(HostPhase.Waiting, code = "482915")
        shot("code-dark")
    }

    @Test fun giveHelp() {
        ui.onNodeWithText("Give help").performClick()
        ui.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        ui.onNodeWithText("Your name").performTextInput("Musa")
        ui.onNodeWithText("Operator key").performTextInput("a-long-private-key")
        shot("operator")
        ui.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        ui.onNodeWithText("Connect").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Six digit code").performTextInput("48x29")
        shot("give-help")
        ui.onNodeWithContentDescription("Six digit code").performTextInput("15")
        ui.onNodeWithText("Connect").assertIsEnabled()
    }
}
