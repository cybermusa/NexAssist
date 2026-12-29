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
    @After fun clean() { Viewer.state.value = ViewerState(); Talk.state.value = TalkState(); Share.list.value = emptyList(); Share.possible.value = false }

    private fun shot(name: String, dialog: Boolean = false) {
        ui.waitForIdle()
        val view = ((if (dialog) ui.onNode(isDialog()) else ui.onAllNodes(isRoot()).onFirst()).fetchSemanticsNode().root as ViewRootForTest).view
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(picture)) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `all keys are on screen during a session`() {
        ui.onNodeWithText("13 ms, direct, 60 fps").assertIsDisplayed()
        for (k in listOf("Back", "Home", "Recents", "Type", "Alerts", "Panel")) ui.onNodeWithText(k).assertIsDisplayed().assertIsEnabled()
        shot("viewer")
        ui.onNodeWithText("End").performClick()
        ui.onNodeWithText("End this session?").assertIsDisplayed()
    }

    @Test fun `without control the keys are off`() {
        Viewer.state.value = live.copy(canControl = false)
        ui.onNodeWithText("View only. Ask them to turn on remote control in NexAssist.").assertIsDisplayed()
        ui.onNodeWithText("Home").assertIsNotEnabled()
    }

    @Test fun `an older client app gets no call or file button`() {
        ui.onNodeWithContentDescription("Talk").assertDoesNotExist()
        ui.onNodeWithContentDescription("Files").assertDoesNotExist()
    }

    @Test fun `calling, talking and hanging up`() {
        Share.possible.value = true
        Talk.state.value = TalkState(possible = true)
        ui.onNodeWithContentDescription("Talk").assertIsDisplayed()
        ui.onNodeWithContentDescription("Files").assertIsDisplayed()
        shot("viewer-ready")
        Talk.state.value = TalkState(TalkPhase.Calling, possible = true)
        ui.onNodeWithContentDescription("Cancel").assertIsDisplayed()
        shot("viewer-calling", dialog = true)
        Talk.state.value = TalkState(TalkPhase.On, possible = true, since = android.os.SystemClock.elapsedRealtime() - 83_000)
        ui.onNodeWithText("1:23", substring = true).assertIsDisplayed()
        shot("viewer-talking")
        ui.onNodeWithText("1:23").performClick()
        for (k in listOf("Mute", "Speaker", "Hang up")) ui.onNodeWithContentDescription(k).assertIsDisplayed()
        shot("viewer-call", dialog = true)
        ui.onNodeWithContentDescription("Hang up").performClick()
        ui.onNodeWithContentDescription("Mute").assertDoesNotExist()
    }

    @Test fun `files on their way, and one being offered`() {
        Share.possible.value = true
        val sent = Transfer(1, true, listOf("Family photo.jpg"), 4_200_000, Stage.Done, 4_200_000)
        val moving = Transfer(2, true, listOf("How to pay.mp4"), 38_000_000, Stage.Moving, 21_000_000)
        Share.list.value = listOf(moving, sent)
        ui.onNodeWithContentDescription("Files").performClick()
        ui.onNodeWithText("Sending, 55% of 38.0 MB").assertIsDisplayed()
        ui.onNodeWithText("Choose files").assertIsDisplayed()
        shot("viewer-files", dialog = true)
        ui.onNodeWithContentDescription("Close").performClick()
        Share.list.value = listOf(Transfer(1, false, listOf("bill.pdf"), 90_000))
        ui.onNodeWithText("They want to send you a file").assertIsDisplayed()
        ui.onNodeWithText("Decline").assertIsDisplayed()
    }
}
