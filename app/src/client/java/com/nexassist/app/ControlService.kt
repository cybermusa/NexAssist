package com.nexassist.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Carries out the helper's taps, swipes and typing. It does nothing unless [HostService] has
 * opened a session that the phone's owner allowed.
 */
class ControlService : AccessibilityService() {
    internal var chip: LinearLayout? = null
        private set
    private val touch = TouchPlayer(this)
    private var active = false
    /** While the owner is being asked something, only the owner's own finger counts. */
    var held = false
        set(on) {
            if (on && !field) touch.lift()
            field = on
        }
    private var card: PromptWindow? = null

    /** Shows [prompt] above whatever app is open, or takes it away. */
    fun show(prompt: Prompt?, helper: String) {
        if (prompt == null) { card?.close(); card = null }
        else (card ?: PromptWindow(this).also { card = it }).show(prompt, helper)
    }

    override fun onServiceConnected() {
        instance = this
        enabled.value = true
        HostService.onControlAvailable()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        endSession()
        instance = null
        enabled.value = false
        HostService.onControlAvailable()
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun beginSession(helper: String, onStop: () -> Unit) {
        active = true
        // The session notification already says who is helping and has a Stop button.
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) showChip(helper, onStop)
    }

    fun endSession() {
        active = false
        held = false
        show(null, "")
        touch.reset()
        chip?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        chip = null
    }

    /** [x] and [y] are pixels on the real screen. */
    fun touch(kind: String, x: Float, y: Float) {
        if (active && !held) touch.add(kind, x, y)
    }

    fun perform(msg: JSONObject) {
        if (!active) return
        when (msg.optString("a")) {
            "key" -> when (msg.optString("k")) {
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "quick" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            }
            "text" -> type(msg.optString("s").take(2000))
            "backspace" -> backspace()
            "enter" -> enter()
        }
    }

    // Typing. Android 13 and later offer a real input connection; older versions edit the field's text.

    private fun connection() =
        if (Build.VERSION.SDK_INT >= 33) inputMethod?.takeIf { it.currentInputStarted }?.currentInputConnection else null

    private fun type(s: String) {
        if (s.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33) connection()?.let { return it.commitText(s, 1, null) }
        edit { text, from, to -> text.replaceRange(from, to, s) to from + s.length }
    }

    private fun backspace() {
        if (Build.VERSION.SDK_INT >= 33) connection()?.let { c ->
            c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
            c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
            return
        }
        edit { text, from, to ->
            val start = if (from == to) (from - 1).coerceAtLeast(0) else from
            text.removeRange(start, to) to start
        }
    }

    private fun enter() {
        if (Build.VERSION.SDK_INT >= 33) connection()?.let { c ->
            val options = inputMethod?.currentInputEditorInfo?.imeOptions ?: 0
            val action = options and EditorInfo.IME_MASK_ACTION
            val hasAction = action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
            if (hasAction && options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0) c.performEditorAction(action)
            else {
                c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            field()?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        } else type("\n")
    }

    private fun field() = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    private fun edit(change: (text: String, from: Int, to: Int) -> Pair<String, Int>) {
        val node = field() ?: return
        // A password field only reveals dots, so its real content can't be extended, only filled.
        val hidden = node.isShowingHintText || node.isPassword
        val text = if (hidden) "" else node.text?.toString().orEmpty()
        val a = node.textSelectionStart.takeIf { !hidden && it in 0..text.length } ?: text.length
        val b = node.textSelectionEnd.takeIf { !hidden && it in 0..text.length } ?: text.length
        val (next, cursor) = change(text, minOf(a, b), maxOf(a, b))
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next)
        })
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        })
    }

    /** For phones with notifications turned off, where the owner would have no Stop button outside the app. */
    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun showChip(helper: String, onStop: () -> Unit) {
        val wm = getSystemService(WindowManager::class.java)
        chip?.let { runCatching { wm.removeView(it) } }
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = 100 * d }
        val label = TextView(this).apply {
            text = "$helper is helping"
            setTextColor(Color.WHITE)
            textSize = 12f
            maxLines = 1
            maxWidth = dp(160)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(10), 0)
        }
        val stop = TextView(this).apply {
            text = "Stop"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pill(0xFFE5484D.toInt())
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener { onStop() }
        }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = pill(0xF2454B58.toInt())
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(label)
            addView(stop)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(4) }
        var startY = 0
        var downY = 0f
        label.setOnTouchListener { _, e -> // drag it out of the way
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startY = lp.y; downY = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    lp.y = (startY + e.rawY - downY).roundToInt().coerceIn(0, resources.displayMetrics.heightPixels - row.height)
                    runCatching { wm.updateViewLayout(row, lp) }
                }
            }
            true
        }
        runCatching { wm.addView(row, lp); chip = row }
    }

    companion object {
        var instance: ControlService? = null
            private set
        val enabled = MutableStateFlow(false)

        /**
         * Whether a button in this app was pressed by the phone's owner. The helper's taps also reach
         * our own buttons, and those must never open the microphone or give files away.
         */
        fun byOwner(): Boolean = (instance?.touch?.quietFor() ?: Long.MAX_VALUE) > 700
    }
}

/**
 * Plays the helper's finger live instead of waiting for it to lift: each batch of points becomes
 * one short stroke that continues the previous one, so scrolling follows the finger.
 */
internal class TouchPlayer(private val service: AccessibilityService) {
    private class Ev(val kind: String, val x: Float, val y: Float)

    private val queue = ArrayDeque<Ev>()
    private var stroke: StrokeDescription? = null
    private var lastX = 0f
    private var lastY = 0f
    private var lastAt = 0L
    private var busy = false
    private var run = 0
    private var endedAt = -1L

    /** Milliseconds since the helper last touched the screen. */
    fun quietFor(): Long = when {
        busy || stroke != null || queue.isNotEmpty() -> 0
        endedAt < 0 -> Long.MAX_VALUE
        else -> SystemClock.uptimeMillis() - endedAt
    }

    /** Takes the helper's finger off the screen where it is. */
    fun lift() { if (busy || stroke != null) add("u", lastX, lastY) }

    fun add(kind: String, x: Float, y: Float) {
        // Whole pixels: Android only continues a stroke that starts exactly where the last one ended.
        queue.addLast(Ev(kind, x.coerceAtLeast(0f).roundToInt().toFloat(), y.coerceAtLeast(0f).roundToInt().toFloat()))
        pump()
    }

    fun reset() {
        if (busy || stroke != null) endedAt = SystemClock.uptimeMillis()
        queue.clear()
        stroke = null
        busy = false
        run++
    }

    private fun pump() {
        if (busy) return
        val old = stroke
        val path = Path()
        if (old == null) {
            while (queue.isNotEmpty() && queue.first().kind != "d") queue.removeFirst()
            val down = queue.removeFirstOrNull() ?: return
            lastX = down.x
            lastY = down.y
        } else if (queue.isEmpty()) return
        path.moveTo(lastX, lastY)
        var up = false
        while (queue.isNotEmpty() && !up) {
            if (queue.first().kind == "d") { up = true; break } // the lift got lost; finish this stroke first
            val e = queue.removeFirst()
            up = e.kind == "u"
            if (abs(e.x - lastX) >= 1 || abs(e.y - lastY) >= 1) path.lineTo(e.x, e.y)
            lastX = e.x
            lastY = e.y
        }
        val now = SystemClock.uptimeMillis()
        val ms = if (old == null) (if (up) 40L else 8L) else ((now - lastAt) * 8 / 10).coerceIn(8, 40)
        lastAt = now
        val mine = run
        val next = runCatching {
            if (old == null) StrokeDescription(path, 0, ms, !up) else old.continueStroke(path, 0, ms, !up)
        }.getOrNull()
        if (next == null) { stroke = null; return }
        busy = true
        stroke = if (up) null else next
        val sent = service.dispatchGesture(
            GestureDescription.Builder().addStroke(next).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) = done(true)
                override fun onCancelled(g: GestureDescription?) = done(false)
                private fun done(ok: Boolean) {
                    if (mine != run) return
                    busy = false
                    endedAt = SystemClock.uptimeMillis()
                    if (!ok) stroke = null
                    pump()
                }
            }, null,
        )
        if (!sent) { busy = false; stroke = null }
    }
}
