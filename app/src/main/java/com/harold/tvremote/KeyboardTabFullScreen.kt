package com.harold.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Orientation policy: both full-screen keyboard variants lock to landscape. */
fun isLandscapeFullScreenMode(mode: FullScreenMode): Boolean =
    mode == FullScreenMode.KEYBOARD || mode == FullScreenMode.KEYBOARD_TOUCHPAD

/** 180-degree rotation policy for landscape full-screen modes. */
fun isLandscapeRotation180Active(
    mode: FullScreenMode,
    forceRotate180: Boolean,
    rotateUi180: Boolean
): Boolean = isLandscapeFullScreenMode(mode) && (forceRotate180 || rotateUi180)

enum class TouchpadPointerAction {
    NONE,
    MOVE_CURSOR,
    DRAG_LEFT,
    SCROLL_VERTICAL,
    LEFT_CLICK_OR_OK,
    RIGHT_CLICK_OR_BACK
}

/** Pure-JVM gesture math for the landscape touchpad surface in [FullScreenKeyboardTouchpad]. */
object TouchpadGestureMath {
    const val LONG_PRESS_MS = 450L

    fun scaleCursorDelta(dx: Float, dy: Float, dpi: Float): Pair<Int, Int> {
        val safeDpi = dpi.coerceIn(0.5f, 3.0f)
        return (dx * safeDpi).roundToInt() to (dy * safeDpi).roundToInt()
    }

    fun hasExceededTouchSlop(
        startX: Float,
        startY: Float,
        currentX: Float,
        currentY: Float,
        touchSlopPx: Float
    ): Boolean = abs(currentX - startX) > touchSlopPx || abs(currentY - startY) > touchSlopPx

    /**
     * Accumulates 2-finger vertical drag pixels and returns `(scrollDelta, remainingAccPx)`.
     * Canonical sign: `> 0` scrolls up, `< 0` scrolls down.
     */
    fun consumeScrollSteps(
        accumulatedDy: Float,
        deltaY: Float,
        stepPx: Float
    ): Pair<Int, Float> {
        if (stepPx <= 0f) return 0 to 0f
        var acc = accumulatedDy + deltaY
        var steps = 0
        while (acc > stepPx) {
            steps += 1
            acc -= stepPx
        }
        while (acc < -stepPx) {
            steps -= 1
            acc += stepPx
        }
        return steps to acc
    }

    fun classifyTapOrLongPress(
        elapsedMs: Long,
        longPressThresholdMs: Long = LONG_PRESS_MS
    ): TouchpadPointerAction = if (elapsedMs >= longPressThresholdMs) {
        TouchpadPointerAction.RIGHT_CLICK_OR_BACK
    } else {
        TouchpadPointerAction.LEFT_CLICK_OR_OK
    }

    fun moveAction(dragLock: Boolean): TouchpadPointerAction =
        if (dragLock) TouchpadPointerAction.DRAG_LEFT else TouchpadPointerAction.MOVE_CURSOR
}

/** Pure-JVM state transitions for drag-lock and pointer gestures on the landscape touchpad. */
data class FullScreenTouchpadState(
    val dragLock: Boolean = false,
    val pointerDown: Boolean = false,
    val dragHeld: Boolean = false,
    val moved: Boolean = false,
    val maxPointers: Int = 0,
    val scrollAccumulatorPx: Float = 0f
) {
    fun toggleDragLock(): FullScreenTouchpadState =
        copy(dragLock = !dragLock, dragHeld = if (dragLock) false else dragHeld)

    fun onGestureStart(pcInput: Boolean): FullScreenTouchpadState =
        copy(
            pointerDown = true,
            dragHeld = pcInput && dragLock,
            moved = false,
            maxPointers = 1,
            scrollAccumulatorPx = 0f
        )

    /**
     * Updates active pointer count and clears [dragHeld] when transitioning into a multi-finger
     * gesture (`activePointers >= 2`) so `MOUSE_LEFT` can be released before scrolling.
     * Returns `(nextState, shouldReleaseDrag)`.
     */
    fun onPointerCountChanged(activePointers: Int): Pair<FullScreenTouchpadState, Boolean> {
        val shouldReleaseDrag = activePointers >= 2 && dragHeld
        val next = copy(
            maxPointers = maxOf(maxPointers, activePointers),
            moved = if (activePointers >= 2) true else moved,
            dragHeld = if (shouldReleaseDrag) false else dragHeld
        )
        return next to shouldReleaseDrag
    }

    fun onSingleFingerMove(exceededSlop: Boolean): Pair<FullScreenTouchpadState, TouchpadPointerAction> {
        val nowMoved = moved || exceededSlop
        val next = copy(moved = nowMoved)
        val action = if (nowMoved) TouchpadGestureMath.moveAction(dragLock && dragHeld) else TouchpadPointerAction.NONE
        return next to action
    }

    fun onTwoFingerVerticalDrag(deltaY: Float, stepPx: Float): Pair<FullScreenTouchpadState, Int> {
        val (steps, remaining) = TouchpadGestureMath.consumeScrollSteps(scrollAccumulatorPx, deltaY, stepPx)
        val next = copy(
            moved = true,
            maxPointers = maxOf(maxPointers, 2),
            dragHeld = false,
            scrollAccumulatorPx = remaining
        )
        return next to steps
    }

    fun onGestureEnd(elapsedMs: Long): Pair<FullScreenTouchpadState, TouchpadPointerAction> {
        val action = when {
            dragHeld -> TouchpadPointerAction.NONE
            !moved && maxPointers == 1 -> TouchpadGestureMath.classifyTapOrLongPress(elapsedMs)
            else -> TouchpadPointerAction.NONE
        }
        val next = copy(
            pointerDown = false,
            dragHeld = false,
            moved = false,
            maxPointers = 0,
            scrollAccumulatorPx = 0f
        )
        return next to action
    }
}

/**
 * Full-screen landscape Keyboard + Touchpad split mode with non-overlapping upper control/touchpad
 * deck (`weight(0.34f)`) and shared 6-row landscape keyboard (`weight(0.66f)`).
 */
@Composable
fun FullScreenKeyboardTouchpad(vm: RemoteViewModel) {
    val pcInput = vm.supportsPcInput
    val padShape = RoundedCornerShape(16.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // ----- Upper deck: Left control rail + Right frosted-glass Landscape Touchpad -----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.34f)
                .clipToBounds(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Left control rail
            Column(
                modifier = Modifier
                    .weight(0.54f)
                    .fillMaxHeight()
                    .clipToBounds(),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Key3D(
                        label = "← Exit",
                        modifier = Modifier.width(66.dp),
                        base = Danger,
                        faceHeight = 27.dp,
                        shape = RoundedCornerShape(10.dp),
                        fontSize = 10.sp
                    ) { vm.setFullScreen(FullScreenMode.NONE) }
                    FullScreenModeSwitcherPill(
                        currentMode = FullScreenMode.KEYBOARD_TOUCHPAD,
                        onSelectMode = { vm.setFullScreen(it) }
                    )
                    DragLockTogglePill(
                        active = vm.dragLock,
                        modifier = Modifier.weight(1f),
                        onToggle = { vm.toggleDragLock() }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Key3D(
                        label = "Vol −",
                        modifier = Modifier.weight(1f),
                        faceHeight = 27.dp,
                        shape = RoundedCornerShape(9.dp),
                        fontSize = 10.sp
                    ) { vm.key(RemoteKey.VOL_DOWN) }
                    Key3D(
                        label = "Mute",
                        modifier = Modifier.weight(1f),
                        faceHeight = 27.dp,
                        shape = RoundedCornerShape(9.dp),
                        fontSize = 10.sp
                    ) { vm.key(RemoteKey.MUTE) }
                    Key3D(
                        label = "Vol +",
                        modifier = Modifier.weight(1f),
                        faceHeight = 27.dp,
                        shape = RoundedCornerShape(9.dp),
                        fontSize = 10.sp
                    ) { vm.key(RemoteKey.VOL_UP) }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Key3D(
                        label = "Left click",
                        modifier = Modifier.weight(1.25f),
                        faceHeight = 28.dp,
                        shape = RoundedCornerShape(10.dp),
                        fontSize = 10.sp
                    ) {
                        if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_LEFT) else vm.key(RemoteKey.OK)
                    }
                    Key3D(
                        label = "Middle",
                        modifier = Modifier.weight(0.85f),
                        faceHeight = 28.dp,
                        shape = RoundedCornerShape(10.dp),
                        fontSize = 10.sp
                    ) {
                        if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_MIDDLE) else vm.key(RemoteKey.MENU)
                    }
                    Key3D(
                        label = "Right click",
                        modifier = Modifier.weight(1.25f),
                        faceHeight = 28.dp,
                        shape = RoundedCornerShape(10.dp),
                        fontSize = 10.sp
                    ) {
                        if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_RIGHT) else vm.key(RemoteKey.BACK)
                    }
                }
            }

            // Right pane: Frosted-glass Landscape Touchpad Surface
            Box(
                modifier = Modifier
                    .weight(0.46f)
                    .fillMaxHeight()
                    .clipToBounds()
                    .clip(padShape)
                    .background(Brush.verticalGradient(listOf(GlassSurfaceElevated, Panel)), padShape)
                    .border(
                        width = if (vm.dragLock) 1.5.dp else 1.dp,
                        color = if (vm.dragLock) DpadGlow else GlassBorder,
                        shape = padShape
                    )
                    .pointerInput(pcInput) {
                        val scrollStep = 18.dp.toPx()
                        val touchSlop = 6.dp.toPx()
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            val downTime = System.currentTimeMillis()
                            val startPos = firstDown.position
                            var gestureState = FullScreenTouchpadState(dragLock = vm.dragLock)
                                .onGestureStart(pcInput = pcInput)

                            if (gestureState.dragHeld) {
                                vm.mouseDown(HidKeyMap.MOUSE_LEFT)
                            }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break

                                    val (countedState, shouldReleaseDrag) = gestureState
                                        .copy(dragLock = vm.dragLock)
                                        .onPointerCountChanged(pressed.size)
                                    gestureState = countedState
                                    if (shouldReleaseDrag) {
                                        vm.mouseUp()
                                    }

                                    if (pressed.size >= 2) {
                                        val avgDy = pressed
                                            .map { it.position.y - it.previousPosition.y }
                                            .average()
                                            .toFloat()
                                        pressed.forEach { it.consume() }
                                        val (nextState, scrollSteps) = gestureState.onTwoFingerVerticalDrag(
                                            deltaY = avgDy,
                                            stepPx = scrollStep
                                        )
                                        gestureState = nextState
                                        if (scrollSteps != 0) {
                                            if (pcInput) {
                                                vm.mouseScroll(scrollSteps)
                                            } else {
                                                val repeatCount = abs(scrollSteps)
                                                val navKey = if (scrollSteps > 0) RemoteKey.UP else RemoteKey.DOWN
                                                repeat(repeatCount) { vm.key(navKey) }
                                            }
                                        }
                                    } else {
                                        val primary = pressed.first()
                                        val dx = primary.position.x - primary.previousPosition.x
                                        val dy = primary.position.y - primary.previousPosition.y
                                        val exceeded = TouchpadGestureMath.hasExceededTouchSlop(
                                            startX = startPos.x,
                                            startY = startPos.y,
                                            currentX = primary.position.x,
                                            currentY = primary.position.y,
                                            touchSlopPx = touchSlop
                                        )
                                        val (nextState, moveAction) = gestureState.onSingleFingerMove(exceeded)
                                        gestureState = nextState
                                        if (moveAction != TouchpadPointerAction.NONE && (dx != 0f || dy != 0f)) {
                                            primary.consume()
                                            val (ix, iy) = TouchpadGestureMath.scaleCursorDelta(dx, dy, vm.dpi)
                                            if (ix != 0 || iy != 0) {
                                                if (pcInput && moveAction == TouchpadPointerAction.DRAG_LEFT) {
                                                    vm.mouseDrag(HidKeyMap.MOUSE_LEFT, ix, iy)
                                                } else {
                                                    vm.moveCursor(ix, iy)
                                                }
                                            }
                                        }
                                    }
                                }
                            } finally {
                                if (gestureState.dragHeld) {
                                    vm.mouseUp()
                                }
                            }

                            val elapsed = System.currentTimeMillis() - downTime
                            val (_, releaseAction) = gestureState.onGestureEnd(elapsed)
                            when (releaseAction) {
                                TouchpadPointerAction.LEFT_CLICK_OR_OK -> {
                                    if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_LEFT) else vm.key(RemoteKey.OK)
                                }
                                TouchpadPointerAction.RIGHT_CLICK_OR_BACK -> {
                                    if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_RIGHT) else vm.key(RemoteKey.BACK)
                                }
                                else -> Unit
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (vm.dragLock) "Drag Lock Active" else "Touchpad",
                        color = if (vm.dragLock) AccentText else TextMain,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = if (pcInput) {
                            "1f move · tap/hold click · 2f scroll"
                        } else {
                            "Slide cursor · tap OK · hold Back"
                        },
                        color = TextDim,
                        fontSize = 10.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            }
        }

        // ----- Lower deck: Shared 6-Row Landscape Keyboard with zero overlap -----
        FullLandscapeKeyboardGrid(
            vm = vm,
            modifier = Modifier
                .weight(0.66f)
                .fillMaxWidth()
        )
    }
}

@Composable
private fun DragLockTogglePill(
    active: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit
) {
    val palette = LocalTvPalette.current
    val pillShape = RoundedCornerShape(50)
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val activeTop = resolveKeyFaceTop(palette.accent, palette, Color.White)
    val bgBrush = if (active) {
        Brush.verticalGradient(listOf(activeTop, palette.accent))
    } else {
        Brush.verticalGradient(listOf(GlassSurfaceElevated, GlassSurface))
    }
    val borderColor = if (active) DpadGlow else GlassBorder

    Box(
        modifier = modifier
            .height(31.dp)
            .clip(pillShape)
            .background(bgBrush, pillShape)
            .border(1.dp, borderColor, pillShape)
            .clickable(role = Role.Button) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                Haptics.vibrateTap(context)
                onToggle()
            }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (active) "Drag Lock ✓" else "Drag Lock",
            color = if (active) Color.White else TextMain,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Full-screen virtual keyboard for PC & Wi-Fi Input Remote. */
@Composable
fun KeyboardTabFullScreen(vm: RemoteViewModel) {
    val pcInput = vm.supportsPcInput

    val shiftOn = (vm.activeModifierBits and HidKeyMap.SHIFT) != 0
    val ctrlOn = (vm.activeModifierBits and HidKeyMap.CTRL) != 0
    val altOn = (vm.activeModifierBits and HidKeyMap.ALT) != 0
    val winOn = (vm.activeModifierBits and HidKeyMap.META) != 0
    val fnOn = vm.fnLayer

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ----- Modifier latches -----
        if (pcInput) {
            Card3D(cornerRadius = 20.dp, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Modifier keys (tap to latch)", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    latchKey("Shift", shiftOn) { vm.toggleModifier(PcKey.SHIFT) }
                    latchKey("Ctrl", ctrlOn) { vm.toggleModifier(PcKey.CTRL) }
                    latchKey("Alt", altOn) { vm.toggleModifier(PcKey.ALT) }
                    latchKey("Win", winOn) { vm.toggleModifier(PcKey.WIN) }
                    latchKey("Fn", fnOn) { vm.toggleFnLayer() }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Key3D("Release All", Modifier.weight(1f), base = Danger, faceHeight = 42.dp, fontSize = 13.sp) {
                        vm.releaseAllModifiers()
                        if (vm.fnLayer) vm.toggleFnLayer()
                    }
                    Text(
                        "Latched modifiers stay held until toggled off. Fn switches to F-key layer.",
                        color = TextDim,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1.4f).align(Alignment.CenterVertically)
                    )
                }
            }
        }

        // ----- QWERTY keyboard -----
        Card3D(cornerRadius = 20.dp, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("QWERTY keyboard", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

            if (fnOn) {
                fnKeyRow(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "⌫")) { key ->
                    when (key) {
                        "⌫" -> vm.sendPcKey(PcKey.BACKSPACE)
                        else -> {
                            val n = key[0].digitToIntOrNull() ?: 1
                            val fKey = when {
                                n == 0 -> PcKey.F10
                                n in 1..9 -> PcKey.valueOf("F$n")
                                else -> PcKey.F1
                            }
                            vm.sendPcKey(fKey)
                        }
                    }
                }
                fnKeyRow(listOf("⇥", "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "[", "]", "\\")) { key ->
                    when (key) {
                        "⇥" -> vm.sendPcKey(PcKey.TAB)
                        else -> vm.sendPcKey(PcKey.valueOf(key))
                    }
                }
                fnKeyRow(listOf("F11", "F12", "A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "'", "↵")) { key ->
                    when (key) {
                        "↵" -> vm.key(RemoteKey.ENTER)
                        else -> vm.sendPcKey(PcKey.valueOf(key))
                    }
                }
                fnKeyRow(listOf("Ctrl", "Win", "Alt", "Space")) { key ->
                    when (key) {
                        "Ctrl" -> vm.toggleModifier(PcKey.CTRL)
                        "Win" -> vm.toggleModifier(PcKey.WIN)
                        "Alt" -> vm.toggleModifier(PcKey.ALT)
                        "Space" -> vm.sendChar(' ')
                    }
                }
            } else {
                keyRow(listOf("`", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "⌫")) { key ->
                    when (key) {
                        "⌫" -> vm.sendPcKey(PcKey.BACKSPACE)
                        else -> vm.sendChar(key[0])
                    }
                }
                keyRow(listOf("⇥", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "[", "]", "\\")) { key ->
                    when (key) {
                        "⇥" -> vm.sendPcKey(PcKey.TAB)
                        else -> vm.sendChar(if (shiftOn) key.uppercase().first() else key.lowercase().first())
                    }
                }
                keyRow(listOf("A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "'", "↵")) { key ->
                    when (key) {
                        "↵" -> vm.key(RemoteKey.ENTER)
                        else -> vm.sendChar(if (shiftOn) key.uppercase().first() else key.lowercase().first())
                    }
                }
                keyRow(listOf("⇧", "Z", "X", "C", "V", "B", "N", "M", ",", ".", "/", "⇧")) { key ->
                    when (key) {
                        "⇧" -> vm.toggleModifier(PcKey.SHIFT)
                        else -> vm.sendChar(if (shiftOn) key.uppercase().first() else key.lowercase().first())
                    }
                }
                keyRow(listOf("Ctrl", "Win", "Alt", "Space")) { key ->
                    when (key) {
                        "Ctrl" -> vm.toggleModifier(PcKey.CTRL)
                        "Win" -> vm.toggleModifier(PcKey.WIN)
                        "Alt" -> vm.toggleModifier(PcKey.ALT)
                        "Space" -> vm.sendChar(' ')
                    }
                }
            }
        }

        // ----- Navigation cluster -----
        Card3D(cornerRadius = 20.dp, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Navigation", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                navKey("Esc") { vm.sendPcKey(PcKey.ESCAPE) }
                navKey("Tab") { vm.sendPcKey(PcKey.TAB) }
                navKey("Del") { vm.sendPcKey(PcKey.DELETE) }
                navKey("Enter", base = Accent) { vm.key(RemoteKey.ENTER) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(modifier = Modifier.weight(1f))
                navKey("↑") { vm.key(RemoteKey.UP) }
                Spacer(modifier = Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                navKey("←") { vm.key(RemoteKey.LEFT) }
                navKey("↓") { vm.key(RemoteKey.DOWN) }
                navKey("→") { vm.key(RemoteKey.RIGHT) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(modifier = Modifier.weight(1f))
                navKey("Space") { vm.sendChar(' ') }
                Spacer(modifier = Modifier.weight(1f))
            }
        }

        // ----- Productivity shortcuts -----
        Card3D(cornerRadius = 20.dp, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Keyboard shortcuts", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            shortcutRow(vm, listOf(PcKey.CTRL_C, PcKey.CTRL_V, PcKey.CTRL_X, PcKey.CTRL_A))
            shortcutRow(vm, listOf(PcKey.CTRL_Z, PcKey.CTRL_S, PcKey.CTRL_P, PcKey.CTRL_F))
            shortcutRow(vm, listOf(PcKey.ALT_TAB, PcKey.WIN_D, PcKey.WIN_L, PcKey.WIN_E))
            shortcutRow(vm, listOf(PcKey.WIN_SHIFT_S, PcKey.PAGE_UP, PcKey.PAGE_DOWN, PcKey.ESCAPE))
        }
    }
}

@Composable
private fun RowScope.latchKey(label: String, isOn: Boolean, onClick: () -> Unit) {
    val base = if (isOn) Accent else KeyBase
    Key3D(
        label = label,
        modifier = Modifier.weight(1f),
        base = base,
        faceHeight = 44.dp,
        fontSize = 13.sp,
        onClick = onClick
    )
}

@Composable
private fun keyRow(keys: List<String>, onKey: (String) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        keys.forEach { key ->
            Key3D(
                label = key,
                modifier = Modifier.weight(1f),
                faceHeight = 46.dp,
                fontSize = 14.sp,
                onClick = { onKey(key) }
            )
        }
    }
}

@Composable
private fun fnKeyRow(keys: List<String>, onKey: (String) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        keys.forEach { key ->
            Key3D(
                label = key,
                modifier = Modifier.weight(1f),
                base = Accent,
                faceHeight = 46.dp,
                fontSize = 12.sp,
                onClick = { onKey(key) }
            )
        }
    }
}

@Composable
private fun RowScope.navKey(label: String, base: Color = KeyBase, onClick: () -> Unit) {
    Key3D(
        label = label,
        modifier = Modifier.weight(1f),
        base = base,
        faceHeight = 44.dp,
        fontSize = 14.sp,
        onClick = onClick
    )
}

@Composable
private fun shortcutRow(vm: RemoteViewModel, keys: List<PcKey>) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEach { k ->
            Key3D(
                label = k.label,
                modifier = Modifier.weight(1f),
                base = Accent,
                faceHeight = 40.dp,
                fontSize = 12.sp,
                onClick = { vm.sendPcKey(k) }
            )
        }
    }
}
