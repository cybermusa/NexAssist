package com.nexassist.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Carries out the helper's taps, swipes, typing, app launches, and UI snapshots. It does nothing
 * unless [HostService] has opened a session that the phone's owner allowed.
 */
class ControlService : AccessibilityService() {
    internal var chip: LinearLayout? = null
        private set
    private val touch = TouchPlayer(this)
    private var active = false

    override fun onServiceConnected() {
        instance = this
        enabled.value = true
        HostService.onControlAvailable()
    }

    override fun onUnbind(intent: Intent?): Boolean {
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
        touch.reset()
        chip?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        chip = null
    }

    /** [x] and [y] are pixels on the real screen. */
    fun touch(kind: String, x: Float, y: Float) {
        if (active) touch.add(kind, x, y)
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
            "scroll" -> scroll(msg.optString("dir"))
        }
    }

    /** Returns launchable apps installed on the client phone, sorted by display label. */
    fun listApps(): List<Pair<String, String>> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val seen = LinkedHashMap<String, String>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == packageName) continue
            if (!seen.containsKey(pkg)) {
                val label = runCatching { ri.loadLabel(pm)?.toString().orEmpty().trim() }.getOrDefault("")
                if (label.isNotEmpty()) seen[pkg] = label
            }
        }
        return seen.entries.map { it.key to it.value }.sortedBy { it.second.lowercase() }
    }

    /** Launches an installed app directly on the client phone. */
    fun launchApp(pkg: String): Boolean {
        if (!active || pkg.isBlank()) return false
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching { startActivity(intent); true }.getOrDefault(false)
    }

    /** Captures a lightweight JSON snapshot of interactive nodes in the active window. */
    fun uiTree(screenW: Int, screenH: Int): JSONObject {
        val out = JSONObject().put("a", "ui")
        val root = rootInActiveWindow ?: return out.put("pkg", "").put("nodes", JSONArray())
        val pkg = root.packageName?.toString().orEmpty()
        out.put("pkg", pkg)
        val nodes = JSONArray()
        val rect = Rect()
        val w = screenW.coerceAtLeast(1).toFloat()
        val h = screenH.coerceAtLeast(1).toFloat()
        val maxNodes = 80
        val maxDepth = 18

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > maxDepth || nodes.length() >= maxNodes) return
            val label = if (node.isPassword) "" else node.text?.toString().orEmpty().trim().take(80)
            val desc = node.contentDescription?.toString().orEmpty().trim().take(80)
            val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty().trim().take(60) else ""
            val clickable = node.isClickable
            val editable = node.isEditable
            val scrollable = node.isScrollable
            val visible = node.isVisibleToUser

            val meaningful = visible && (clickable || editable || scrollable || label.isNotEmpty() || desc.isNotEmpty())
            if (meaningful && (label.isNotEmpty() || desc.isNotEmpty() || hint.isNotEmpty() || editable)) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    val cx = (rect.centerX() / w).coerceIn(0f, 1f)
                    val cy = (rect.centerY() / h).coerceIn(0f, 1f)
                    nodes.put(
                        JSONObject()
                            .put("t", label)
                            .put("d", desc)
                            .put("h", hint)
                            .put("x", cx.toDouble())
                            .put("y", cy.toDouble())
                            .put("c", clickable)
                            .put("e", editable)
                            .put("s", scrollable)
                    )
                }
            }
            for (i in 0 until node.childCount) {
                if (nodes.length() >= maxNodes) break
                val child = node.getChild(i)
                walk(child, depth + 1)
                @Suppress("DEPRECATION")
                child?.recycle()
            }
        }

        walk(root, 0)
        @Suppress("DEPRECATION")
        root.recycle()
        return out.put("nodes", nodes)
    }

    private fun scroll(dir: String) {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val startY = if (dir == "up") dm.heightPixels * 0.30f else dm.heightPixels * 0.75f
        val endY = if (dir == "up") dm.heightPixels * 0.75f else dm.heightPixels * 0.30f
        val path = Path().apply { moveTo(cx, startY); lineTo(cx, endY) }
        val stroke = StrokeDescription(path, 0, 260, false)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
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

    /**
     * Minimal draggable Stop chip for phones with notifications turned off, where the owner would
     * otherwise have no Stop button outside the app. Tapping the badge expands/collapses it so it
     * stays out of the way of headers in apps like WhatsApp.
     */
    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun showChip(helper: String, onStop: () -> Unit) {
        val wm = getSystemService(WindowManager::class.java)
        chip?.let { runCatching { wm.removeView(it) } }
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = 100 * d }
        var expanded = false

        val dot = TextView(this).apply {
            text = "●"
            setTextColor(0xFFE5484D.toInt())
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(6), dp(4))
        }
        val label = TextView(this).apply {
            text = helper
            setTextColor(Color.WHITE)
            textSize = 11f
            maxLines = 1
            maxWidth = dp(110)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(2), 0, dp(8), 0)
            visibility = View.GONE
        }
        val stop = TextView(this).apply {
            text = "Stop"
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pill(0xFFE5484D.toInt())
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { onStop() }
        }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = pill(0xE6131C2E.toInt())
            setPadding(dp(3), dp(3), dp(3), dp(3))
            addView(dot)
            addView(label)
            addView(stop)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(6)
            y = dp(40)
        }
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var moved = false
        dot.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    downX = e.rawX
                    downY = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (downX - e.rawX).roundToInt()
                    val dy = (e.rawY - downY).roundToInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) moved = true
                    lp.x = (startX + dx).coerceIn(0, resources.displayMetrics.widthPixels - row.width)
                    lp.y = (startY + dy).coerceIn(0, resources.displayMetrics.heightPixels - row.height)
                    runCatching { wm.updateViewLayout(row, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    expanded = !expanded
                    label.visibility = if (expanded) View.VISIBLE else View.GONE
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

    fun add(kind: String, x: Float, y: Float) {
        // Whole pixels: Android only continues a stroke that starts exactly where the last one ended.
        queue.addLast(Ev(kind, x.coerceAtLeast(0f).roundToInt().toFloat(), y.coerceAtLeast(0f).roundToInt().toFloat()))
        pump()
    }

    fun reset() {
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
                    if (!ok) stroke = null
                    pump()
                }
            }, null,
        )
        if (!sent) { busy = false; stroke = null }
    }
}
