package com.nexassist.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
        Talk.state.value = TalkState()
        Share.list.value = emptyList()
        Share.possible.value = false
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

    @Test fun settings() {
        ui.onNodeWithText("Settings").performClick()
        ui.onNodeWithText("Remote control").assertIsDisplayed()
        ui.onNodeWithText("Not allowed").assertIsDisplayed()
        shot("settings")
        HostService.state.value = HostState(HostPhase.Requested, "482915", "Musa")
        ui.onNodeWithText("Let Musa help you?").assertIsDisplayed()
    }

    @Test fun `an update never interrupts a session`() {
        Updater.state.value = UpdateState.Available(Release(99, "9.0", "Notes", "https://x", "0"))
        HostService.state.value = HostState(HostPhase.Live, "482915", "Musa")
        ui.onNodeWithText("Stop session").assertIsDisplayed()
        ui.onNodeWithText("Download and install").assertDoesNotExist()
    }

    @Test fun getHelp() {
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

    private fun live() { HostService.state.value = HostState(HostPhase.Live, "482915", "Musa"); Share.possible.value = true }

    @Test fun `talking in the app`() {
        live()
        Talk.state.value = TalkState(possible = true)
        ui.onNodeWithText("Talk").assertIsDisplayed()
        ui.onNodeWithText("Send files").assertIsDisplayed()
        shot("live-ready")
        Talk.state.value = TalkState(TalkPhase.Ringing, possible = true)
        ui.onNodeWithText("Musa wants to talk with you").assertIsDisplayed()
        ui.onNodeWithText("Answer").assertIsDisplayed()
        shot("live-ringing", dialog = true)
        Talk.state.value = TalkState(TalkPhase.On, possible = true, since = android.os.SystemClock.elapsedRealtime() - 83_000)
        ui.onNodeWithContentDescription("Hang up").assertIsDisplayed()
        shot("live-call")
        Talk.state.value = Talk.state.value.copy(listenOnly = true)
        ui.onNodeWithContentDescription("Allow mic").assertIsDisplayed()
    }

    @Test fun `a file has to be accepted`() {
        live()
        Share.list.value = listOf(Transfer(1, false, listOf("Helper.apk"), 7_300_000))
        ui.onNodeWithText("Musa wants to send you a file").assertIsDisplayed()
        ui.onNodeWithText("This includes an app.", substring = true).assertIsDisplayed()
        shot("live-file", dialog = true)
        Share.list.value = listOf(Transfer(1, false, listOf("How to pay.mp4"), 38_000_000, Stage.Done, 38_000_000), Transfer(2, true, listOf("bill.pdf", "photo.jpg"), 900_000, Stage.Moving, 450_000))
        ui.onNodeWithText("Saved in Downloads. Tap to open.").performScrollTo().assertIsDisplayed()
        shot("live-files")
    }

    @Test @Config(qualifiers = "w360dp-h760dp-night-xhdpi") fun callDark() {
        live()
        Talk.state.value = TalkState(TalkPhase.On, possible = true, since = android.os.SystemClock.elapsedRealtime() - 83_000)
        shot("live-call-dark")
    }
}
