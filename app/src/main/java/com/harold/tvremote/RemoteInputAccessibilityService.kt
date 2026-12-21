package com.harold.tvremote

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Separate AccessibilityService for Android-to-Android remote keyboard & mouse injection.
 * Kept strictly isolated from ForceRotateAccessibilityService so force-rotate's
 * canRetrieveWindowContent="false" Samsung One UI compatibility is never affected.
 */
class RemoteInputAccessibilityService : AccessibilityService(), InputEventSink {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var cursorX = 360f
    private var cursorY = 640f
    private var cursorInitialized = false

    private var windowManager: WindowManager? = null
    private var cursorView: CursorOverlayView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private val hideCursorRunnable = Runnable { setCursorVisible(false) }

    private var activeDragStroke: GestureDescription.StrokeDescription? = null
    private var lastDragX = 0f
    private var lastDragY = 0f

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        initCursorCenter()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Focus & window lookup are performed on demand via rootInActiveWindow.
    }

    override fun onInterrupt() {
        activeDragStroke = null
        removeCursorOverlay()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        mainHandler.removeCallbacksAndMessages(null)
        removeCursorOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        mainHandler.removeCallbacksAndMessages(null)
        removeCursorOverlay()
        super.onDestroy()
    }

    private fun displayBounds(): Pair<Float, Float> {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getRealMetrics(dm)
        val w = if (dm.widthPixels > 0) dm.widthPixels.toFloat() else resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(720f)
        val h = if (dm.heightPixels > 0) dm.heightPixels.toFloat() else resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1280f)
        return w to h
    }

    private fun initCursorCenter() {
        if (cursorInitialized) return
        val (w, h) = displayBounds()
        cursorX = w / 2f
        cursorY = h / 2f
        cursorInitialized = true
    }

    private fun clampCursor() {
        initCursorCenter()
        val (w, h) = displayBounds()
        cursorX = cursorX.coerceIn(1f, (w - 2f).coerceAtLeast(1f))
        cursorY = cursorY.coerceIn(1f, (h - 2f).coerceAtLeast(1f))
    }

    private fun showAndMoveCursorOverlay() {
        mainHandler.post {
            try {
                val wm = windowManager ?: return@post
                val sizePx = (24 * resources.displayMetrics.density).toInt().coerceAtLeast(16)
                if (cursorView == null) {
                    val view = CursorOverlayView(this)
                    val params = WindowManager.LayoutParams(
                        sizePx,
                        sizePx,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.START
                        x = (cursorX - sizePx / 2f).toInt()
                        y = (cursorY - sizePx / 2f).toInt()
                    }
                    wm.addView(view, params)
                    cursorView = view
                    cursorParams = params
                } else {
                    val params = cursorParams ?: return@post
                    params.x = (cursorX - sizePx / 2f).toInt()
                    params.y = (cursorY - sizePx / 2f).toInt()
                    cursorView?.visibility = View.VISIBLE
                    wm.updateViewLayout(cursorView, params)
                }
                mainHandler.removeCallbacks(hideCursorRunnable)
                mainHandler.postDelayed(hideCursorRunnable, 4_000L)
            } catch (_: Exception) {
            }
        }
    }

    private fun setCursorVisible(visible: Boolean) {
        try {
            cursorView?.visibility = if (visible) View.VISIBLE else View.GONE
        } catch (_: Exception) {
        }
    }

    private fun removeCursorOverlay() {
        val view = cursorView ?: return
        cursorView = null
        cursorParams = null
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        }
    }

    // ---- InputEventSink implementation ----

    override fun onRemoteKey(key: RemoteKey, action: String) {
        mainHandler.post {
            when (key) {
                RemoteKey.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
                RemoteKey.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
                RemoteKey.MENU -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                RemoteKey.VOL_UP -> adjustSystemVolume(AudioManager.ADJUST_RAISE)
                RemoteKey.VOL_DOWN -> adjustSystemVolume(AudioManager.ADJUST_LOWER)
                RemoteKey.MUTE -> adjustSystemVolume(AudioManager.ADJUST_TOGGLE_MUTE)
                RemoteKey.ENTER -> performEnterOnFocusedOrTap()
                RemoteKey.OK -> dispatchTapAtCursor(longPress = false)
                RemoteKey.UP -> performSwipeScroll(1)
                RemoteKey.DOWN -> performSwipeScroll(-1)
                RemoteKey.LEFT -> moveSelectionOrCursor(-40, 0)
                RemoteKey.RIGHT -> moveSelectionOrCursor(40, 0)
                RemoteKey.DIGIT_0, RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3,
                RemoteKey.DIGIT_4, RemoteKey.DIGIT_5, RemoteKey.DIGIT_6, RemoteKey.DIGIT_7,
                RemoteKey.DIGIT_8, RemoteKey.DIGIT_9 -> {
                    val d = key.name.removePrefix("DIGIT_")
                    spliceTextIntoFocused(d)
                }
                else -> Unit
            }
        }
    }

    override fun onPcKey(key: PcKey) {
        mainHandler.post {
            when (key) {
                PcKey.ESCAPE -> performGlobalAction(GLOBAL_ACTION_BACK)
                PcKey.WIN -> performGlobalAction(GLOBAL_ACTION_HOME)
                PcKey.MENU_KEY -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                PcKey.BACKSPACE -> backspaceFocused()
                PcKey.DELETE -> deleteForwardFocused()
                PcKey.SPACE -> spliceTextIntoFocused(" ")
                PcKey.TAB -> moveFocusDirection(View.FOCUS_FORWARD)
                PcKey.CTRL_C -> performFocusedNodeAction(AccessibilityNodeInfo.ACTION_COPY)
                PcKey.CTRL_V -> performFocusedNodeAction(AccessibilityNodeInfo.ACTION_PASTE)
                PcKey.CTRL_X -> performFocusedNodeAction(AccessibilityNodeInfo.ACTION_CUT)
                PcKey.CTRL_A -> selectAllFocused()
                PcKey.PAGE_UP -> performSwipeScroll(3)
                PcKey.PAGE_DOWN -> performSwipeScroll(-3)
                PcKey.BRIGHTNESS_UP -> adjustSystemBrightness(26)
                PcKey.BRIGHTNESS_DOWN -> adjustSystemBrightness(-26)
                else -> {
                    val hid = HidKeyMap.forPcKey(key)
                    handleDecodedHid(HidUsageDecoder.decode(hid.modifier, hid.usage))
                }
            }
        }
    }

    private fun adjustSystemBrightness(delta: Int) {
        if (!Settings.System.canWrite(this)) return
        try {
            val cr = contentResolver
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
            val next = (current + delta).coerceIn(10, 255)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, next)
        } catch (_: Exception) {
        }
    }

    override fun onCombo(modifiers: Int, usage: Int) {
        mainHandler.post {
            handleDecodedHid(HidUsageDecoder.decode(modifiers, usage))
        }
    }

    override fun onKeyDown(modifiers: Int, usage: Int) {
        if (usage != 0) {
            onCombo(modifiers, usage)
        }
    }

    override fun onReleaseAll() {
        // No persistent key state on Android Accessibility target
    }

    override fun onChar(ch: String, modifiers: Int) {
        if (ch.isEmpty()) return
        mainHandler.post {
            val c = ch.first()
            if ((modifiers and HidKeyMap.CTRL) != 0) {
                when (c.lowercaseChar()) {
                    'c' -> { performFocusedNodeAction(AccessibilityNodeInfo.ACTION_COPY); return@post }
                    'v' -> { performFocusedNodeAction(AccessibilityNodeInfo.ACTION_PASTE); return@post }
                    'x' -> { performFocusedNodeAction(AccessibilityNodeInfo.ACTION_CUT); return@post }
                    'a' -> { selectAllFocused(); return@post }
                }
            }
            if (c == '\n') {
                performEnterOnFocusedOrTap()
            } else {
                spliceTextIntoFocused(c.toString())
            }
        }
    }

    override fun onText(text: String) {
        if (text.isEmpty()) return
        mainHandler.post { spliceTextIntoFocused(text) }
    }

    override fun onMouseMove(dx: Int, dy: Int) {
        mainHandler.post {
            initCursorCenter()
            cursorX += dx
            cursorY += dy
            clampCursor()
            showAndMoveCursorOverlay()
        }
    }

    override fun onMouseClick(buttons: Int) {
        mainHandler.post {
            clampCursor()
            showAndMoveCursorOverlay()
            when {
                (buttons and HidKeyMap.MOUSE_RIGHT) != 0 -> dispatchTapAtCursor(longPress = true)
                (buttons and HidKeyMap.MOUSE_MIDDLE) != 0 -> performGlobalAction(GLOBAL_ACTION_HOME)
                else -> dispatchTapAtCursor(longPress = false)
            }
        }
    }

    override fun onMouseDown(buttons: Int) {
        mainHandler.post {
            clampCursor()
            showAndMoveCursorOverlay()
            val path = Path().apply { moveTo(cursorX, cursorY) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 40L, true)
            activeDragStroke = stroke
            lastDragX = cursorX
            lastDragY = cursorY
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }

    override fun onMouseDrag(buttons: Int, dx: Int, dy: Int) {
        mainHandler.post {
            initCursorCenter()
            cursorX += dx
            cursorY += dy
            clampCursor()
            showAndMoveCursorOverlay()
            val stroke = activeDragStroke ?: return@post
            val path = Path().apply {
                moveTo(lastDragX, lastDragY)
                lineTo(cursorX, cursorY)
            }
            val nextStroke = stroke.continueStroke(path, 0L, 30L, true)
            activeDragStroke = nextStroke
            lastDragX = cursorX
            lastDragY = cursorY
            dispatchGesture(GestureDescription.Builder().addStroke(nextStroke).build(), null, null)
        }
    }

    override fun onMouseUp(buttons: Int) {
        mainHandler.post {
            val stroke = activeDragStroke ?: return@post
            activeDragStroke = null
            val path = Path().apply {
                moveTo(lastDragX, lastDragY)
                lineTo(cursorX, cursorY)
            }
            val endStroke = stroke.continueStroke(path, 0L, 20L, false)
            dispatchGesture(GestureDescription.Builder().addStroke(endStroke).build(), null, null)
        }
    }

    override fun onMouseScroll(delta: Int) {
        if (delta == 0) return
        mainHandler.post { performSwipeScroll(delta) }
    }

    // ---- Gesture & Node Helpers ----

    private fun handleDecodedHid(decoded: DecodedHidInput?) {
        when (decoded) {
            is DecodedHidInput.TextChar -> {
                if (decoded.ch == '\n') performEnterOnFocusedOrTap()
                else spliceTextIntoFocused(decoded.ch.toString())
            }
            is DecodedHidInput.Special -> onPcKey(decoded.key)
            is DecodedHidInput.Nav -> onRemoteKey(decoded.key, "tap")
            is DecodedHidInput.EditAction -> when (decoded.name) {
                "COPY" -> performFocusedNodeAction(AccessibilityNodeInfo.ACTION_COPY)
                "PASTE" -> performFocusedNodeAction(AccessibilityNodeInfo.ACTION_PASTE)
                "CUT" -> performFocusedNodeAction(AccessibilityNodeInfo.ACTION_CUT)
                "SELECT_ALL" -> selectAllFocused()
            }
            null -> Unit
        }
    }

    private fun dispatchTapAtCursor(longPress: Boolean) {
        val path = Path().apply { moveTo(cursorX, cursorY) }
        val duration = if (longPress) 550L else 50L
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    /**
     * Canonical scroll sign: delta > 0 = scroll UP (finger swipes downward),
     * delta < 0 = scroll DOWN (finger swipes upward).
     */
    private fun performSwipeScroll(delta: Int) {
        clampCursor()
        val (w, h) = displayBounds()
        val cx = cursorX.coerceIn(w * 0.1f, w * 0.9f)
        val cy = cursorY.coerceIn(h * 0.2f, h * 0.8f)
        val distance = (kotlin.math.abs(delta) * 90f).coerceIn(140f, h * 0.45f)
        val startY = (cy - if (delta > 0) distance / 2f else -distance / 2f).coerceIn(20f, h - 20f)
        val endY = (cy + if (delta > 0) distance / 2f else -distance / 2f).coerceIn(20f, h - 20f)
        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 180L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun moveSelectionOrCursor(dx: Int, dy: Int) {
        onMouseMove(dx, dy)
    }

    private fun adjustSystemVolume(direction: Int) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.adjustVolume(direction, AudioManager.FLAG_SHOW_UI)
        } catch (_: Exception) {
        }
    }

    private fun findFocusedInputNode(): AccessibilityNodeInfo? {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return null
        return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
    }

    private fun currentEditableText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
            return ""
        }
        return node.text?.toString().orEmpty()
    }

    private fun spliceTextIntoFocused(addition: String) {
        val node = findFocusedInputNode() ?: return
        try {
            val existing = currentEditableText(node)
            val rawStart = node.textSelectionStart
            val rawEnd = node.textSelectionEnd
            val start = if (rawStart in 0..existing.length) rawStart else existing.length
            val end = if (rawEnd in start..existing.length) rawEnd else start
            val updated = buildString {
                append(existing, 0, start)
                append(addition)
                append(existing, end, existing.length)
            }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            val newCursor = start + addition.length
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newCursor)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newCursor)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun backspaceFocused() {
        val node = findFocusedInputNode() ?: return
        try {
            val existing = currentEditableText(node)
            if (existing.isEmpty()) return
            val rawStart = node.textSelectionStart
            val rawEnd = node.textSelectionEnd
            val start = if (rawStart in 0..existing.length) rawStart else existing.length
            val end = if (rawEnd in start..existing.length) rawEnd else start
            val (delStart, delEnd) = if (end > start) {
                start to end
            } else if (start > 0) {
                (start - 1) to start
            } else {
                return
            }
            val updated = existing.removeRange(delStart, delEnd)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, delStart)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, delStart)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun deleteForwardFocused() {
        val node = findFocusedInputNode() ?: return
        try {
            val existing = currentEditableText(node)
            if (existing.isEmpty()) return
            val rawStart = node.textSelectionStart
            val rawEnd = node.textSelectionEnd
            val start = if (rawStart in 0..existing.length) rawStart else existing.length
            val end = if (rawEnd in start..existing.length) rawEnd else start
            val (delStart, delEnd) = if (end > start) {
                start to end
            } else if (start < existing.length) {
                start to (start + 1)
            } else {
                return
            }
            val updated = existing.removeRange(delStart, delEnd)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, delStart)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, delStart)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun performEnterOnFocusedOrTap() {
        val node = findFocusedInputNode()
        if (node == null) {
            dispatchTapAtCursor(longPress = false)
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                    return
                }
            }
            if (node.isEditable) {
                spliceTextIntoFocused("\n")
            } else {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun performFocusedNodeAction(actionId: Int) {
        val node = findFocusedInputNode() ?: return
        try {
            node.performAction(actionId)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun selectAllFocused() {
        val node = findFocusedInputNode() ?: return
        try {
            val len = currentEditableText(node).length
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun moveFocusDirection(direction: Int) {
        val node = findFocusedInputNode() ?: return
        try {
            val next = node.focusSearch(direction)
            next?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            @Suppress("DEPRECATION")
            next?.recycle()
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private class CursorOverlayView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF5A26")
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = (minOf(width, height) / 2f - 3f).coerceAtLeast(4f)
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)
        }
    }

    companion object {
        @Volatile
        var instance: RemoteInputAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, RemoteInputAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
        }
    }
}
