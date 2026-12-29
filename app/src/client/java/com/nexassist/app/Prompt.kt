package com.nexassist.app

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** Something the helper wants that only the phone's owner may agree to: a call, or a file when [file] is set. */
data class Prompt(val file: Transfer? = null) {
    val yes get() = if (file != null) "Accept" else "Answer"
    val no get() = "Decline"
    fun title(helper: String) = if (file != null) "$helper wants to send you ${if (file.names.size == 1) "a file" else "${file.names.size} files"}" else "$helper wants to talk with you"
    fun detail() = if (file != null) offerText(file) else "Your microphone turns on when you answer."
}

internal fun prompt(t: TalkState, files: List<Transfer>): Prompt? = when {
    t.phase == TalkPhase.Ringing -> Prompt()
    else -> files.lastOrNull { !it.mine && it.stage == Stage.Asking }?.let { Prompt(it) }
}

@Composable
internal fun PromptBody(p: Prompt, helper: String, yes: () -> Unit, no: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (p.file != null) RoundIcon(p.file) else Avatar(helper, Icons.Rounded.PhoneAndroid, 52.dp)
        Column(Modifier.padding(start = 16.dp).weight(1f)) {
            Text(p.title(helper), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(p.detail(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 7, overflow = TextOverflow.Ellipsis)
        }
    }
    Gap(18)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Primary(p.no, Modifier.weight(1f), color = Red, icon = if (p.file != null) Icons.Rounded.Close else Icons.Rounded.CallEnd, onClick = no)
        Primary(p.yes, Modifier.weight(1f), color = Green, icon = if (p.file != null) Icons.Rounded.Check else Icons.Rounded.Call, onClick = yes)
    }
}

@Composable
private fun RoundIcon(t: Transfer) = Box(Modifier.size(52.dp).paint(Color.Unspecified, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
    Icon(fileIcon(t.names[0], t.names.size), null, Modifier.size(26.dp), tint = LocalLook.current.onButton)
}

/** The question as a glass card at the top of the screen, above other apps. */
internal class PromptWindow(private val c: Context) {
    private val now = mutableStateOf<Pair<Prompt, String>?>(null)
    private val owner = object : SavedStateRegistryOwner {
        val life = LifecycleRegistry(this)
        val saved = SavedStateRegistryController.create(this)
        override val lifecycle get() = life
        override val savedStateRegistry get() = saved.savedStateRegistry
    }
    private val wm = c.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null

    fun show(p: Prompt, helper: String) {
        now.value = p to helper
        if (view != null) return
        if (owner.life.currentState == Lifecycle.State.INITIALIZED) owner.saved.performRestore(null)
        owner.life.currentState = Lifecycle.State.RESUMED
        val v = ComposeView(c).apply {
            setViewTreeLifecycleOwner(owner as LifecycleOwner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                NexTheme {
                    now.value?.let { (p, name) ->
                        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.widthIn(max = 440.dp).glass(RoundedCornerShape(30.dp), solid = .95f, shadow = 12.dp).padding(18.dp)) {
                                PromptBody(p, name, { HostService.byOwner(c) { HostService.yes(c, p) } }, { HostService.no(p) })
                            }
                        }
                    }
                }
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            title = "NexAssist question"
            // Below the clock and Android's own screen sharing and microphone signs, never over them.
            val id = c.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (id != 0) y = c.resources.getDimensionPixelSize(id)
        }
        runCatching { wm.addView(v, lp); view = v }
    }

    fun close() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        owner.life.currentState = Lifecycle.State.DESTROYED
    }
}
