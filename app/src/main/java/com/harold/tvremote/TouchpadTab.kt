package com.harold.tvremote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun TouchpadTab(vm: RemoteViewModel) {
    TouchpadSurfaceLayout(vm = vm, fullScreen = false)
}

/** Full-screen Mouse / Touchpad mode with guaranteed-visible Left/Middle/Right click & Volume controls. */
@Composable
fun FullScreenTouchpad(vm: RemoteViewModel) {
    TouchpadSurfaceLayout(vm = vm, fullScreen = true)
}

@Composable
private fun TouchpadSurfaceLayout(vm: RemoteViewModel, fullScreen: Boolean) {
    var cursorMode by rememberSaveable { mutableStateOf(true) }
    var showTuning by rememberSaveable { mutableStateOf(false) }
    val pcInput = vm.supportsPcInput
    val padShape = RoundedCornerShape(if (fullScreen) 24.dp else 28.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = if (fullScreen) 12.dp else 18.dp,
                vertical = if (fullScreen) 8.dp else 4.dp
            ),
        verticalArrangement = Arrangement.spacedBy(if (fullScreen) 8.dp else 10.dp)
    ) {
        // ----- Top action bar: Mode toggle + Full screen toggle (+ tuning toggle for PC/Android input) -----
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (fullScreen) {
                Key3D(
                    label = "← Exit",
                    modifier = Modifier.width(84.dp),
                    base = Danger,
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) { vm.setFullScreen(FullScreenMode.NONE) }
            }
            Key3D(
                if (pcInput) "PC Mouse" else "Cursor",
                Modifier.weight(1f),
                base = if (cursorMode) Accent else KeyBase,
                faceHeight = 48.dp,
                fontSize = 13.sp
            ) { cursorMode = true }
            Key3D(
                "Swipe keys",
                Modifier.weight(1f),
                base = if (cursorMode) KeyBase else Accent,
                faceHeight = 48.dp,
                fontSize = 13.sp
            ) { cursorMode = false }
            if (pcInput) {
                Key3D(
                    if (showTuning) "DPI ▲" else "DPI ▼",
                    Modifier.width(72.dp),
                    base = if (showTuning || vm.dragLock) Accent else KeyBase,
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) { showTuning = !showTuning }
            }
            if (!fullScreen) {
                Key3D(
                    label = "Full",
                    modifier = Modifier.width(64.dp),
                    base = Accent,
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) { vm.setFullScreen(FullScreenMode.TOUCHPAD) }
            }
        }

        // Collapsible DPI & Drag Lock panel so it never crowds out the click & volume rows
        if (pcInput) {
            AnimatedVisibility(visible = showTuning) {
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("DPI", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = vm.dpi,
                            onValueChange = { vm.dpi = it },
                            valueRange = 0.5f..3.0f,
                            modifier = Modifier.weight(1f)
                        )
                        Text("${(vm.dpi * 100).roundToInt()}%", color = TextDim, fontSize = 12.sp)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Drag lock (hold left click while moving)",
                            color = TextDim,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = vm.dragLock, onCheckedChange = { vm.toggleDragLock() })
                    }
                }
            }
        }

        // ----- Flexible Solid Material 3 Trackpad surface (weight(1f) ONLY) -----
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(padShape)
                .background(Panel, padShape)
                .border(
                    width = if (vm.dragLock) 1.5.dp else 1.dp,
                    color = if (vm.dragLock) Accent else BorderSubtle,
                    shape = padShape
                )
                .pointerInput(cursorMode, pcInput) {
                    val keyStep = 28.dp.toPx()
                    val scrollStep = 18.dp.toPx()
                    val touchSlop = 6.dp.toPx()
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downTime = System.currentTimeMillis()
                        val startPos = firstDown.position
                        var moved = false
                        var accX = 0f
                        var accY = 0f
                        var scrollAcc = 0f
                        var maxPointers = 1
                        var dragStarted = false

                        if (cursorMode && pcInput && vm.dragLock) {
                            vm.mouseDown(HidKeyMap.MOUSE_LEFT)
                            dragStarted = true
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size > maxPointers) maxPointers = pressed.size

                            if (pressed.size >= 2 && cursorMode && pcInput) {
                                moved = true
                                val avgDy = pressed.map { it.position.y - it.previousPosition.y }.average().toFloat()
                                pressed.forEach { it.consume() }
                                scrollAcc += avgDy
                                while (scrollAcc > scrollStep) {
                                    vm.mouseScroll(1)
                                    scrollAcc -= scrollStep
                                }
                                while (scrollAcc < -scrollStep) {
                                    vm.mouseScroll(-1)
                                    scrollAcc += scrollStep
                                }
                            } else {
                                val primary = pressed.first()
                                val dx = primary.position.x - primary.previousPosition.x
                                val dy = primary.position.y - primary.previousPosition.y
                                if (!moved &&
                                    (abs(primary.position.x - startPos.x) > touchSlop ||
                                        abs(primary.position.y - startPos.y) > touchSlop)
                                ) {
                                    moved = true
                                }
                                if (moved && (dx != 0f || dy != 0f)) {
                                    primary.consume()
                                    if (cursorMode) {
                                        val ix = (dx * vm.dpi).roundToInt()
                                        val iy = (dy * vm.dpi).roundToInt()
                                        if (ix != 0 || iy != 0) {
                                            if (vm.dragLock) {
                                                vm.mouseDrag(HidKeyMap.MOUSE_LEFT, ix, iy)
                                            } else {
                                                vm.moveCursor(ix, iy)
                                            }
                                        }
                                    } else {
                                        accX += dx
                                        accY += dy
                                        while (accX > keyStep) { vm.key(RemoteKey.RIGHT); accX -= keyStep }
                                        while (accX < -keyStep) { vm.key(RemoteKey.LEFT); accX += keyStep }
                                        while (accY > keyStep) { vm.key(RemoteKey.DOWN); accY -= keyStep }
                                        while (accY < -keyStep) { vm.key(RemoteKey.UP); accY += keyStep }
                                    }
                                }
                            }
                        }

                        if (dragStarted) {
                            vm.mouseUp()
                        } else if (!moved && maxPointers == 1) {
                            val elapsed = System.currentTimeMillis() - downTime
                            if (cursorMode && pcInput) {
                                if (elapsed >= 450L) {
                                    vm.mouseClick(HidKeyMap.MOUSE_RIGHT)
                                } else {
                                    vm.mouseClick(HidKeyMap.MOUSE_LEFT)
                                }
                            } else {
                                vm.key(if (elapsed >= 450L) RemoteKey.BACK else RemoteKey.OK)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = when {
                    cursorMode && pcInput ->
                        "1 finger: move cursor · 2 fingers: scroll\nTap: Left click · Hold: Right click"
                    cursorMode ->
                        "Slide to move the cursor\nTap for OK, hold for Back"
                    else ->
                        "Swipe to move the highlight\nTap for OK, hold for Back"
                },
                color = TextDim,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
        }

        // ----- Always-visible Left / Middle / Right click + Scroll dock -----
        if (cursorMode) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key3D(
                    "Left click",
                    Modifier.weight(1.2f),
                    faceHeight = 48.dp,
                    fontSize = 13.sp
                ) {
                    if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_LEFT) else vm.key(RemoteKey.OK)
                }
                Key3D(
                    "Middle",
                    Modifier.weight(0.85f),
                    faceHeight = 48.dp,
                    fontSize = 13.sp
                ) {
                    if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_MIDDLE) else vm.key(RemoteKey.MENU)
                }
                Key3D(
                    "Right click",
                    Modifier.weight(1.2f),
                    faceHeight = 48.dp,
                    fontSize = 13.sp
                ) {
                    if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_RIGHT) else vm.key(RemoteKey.BACK)
                }
            }
        }

        // ----- Always-visible Volume & Scroll bar -----
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (cursorMode && pcInput) {
                Key3D("Scr ▲", Modifier.weight(0.85f), faceHeight = 48.dp, fontSize = 12.sp) {
                    vm.mouseScroll(2)
                }
                Key3D("Scr ▼", Modifier.weight(0.85f), faceHeight = 48.dp, fontSize = 12.sp) {
                    vm.mouseScroll(-2)
                }
            }
            Key3D("Vol −", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.key(RemoteKey.VOL_DOWN)
            }
            Key3D("Mute", Modifier.weight(0.9f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.key(RemoteKey.MUTE)
            }
            Key3D("Vol +", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.key(RemoteKey.VOL_UP)
            }
        }
        if (pcInput) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key3D("Bright −", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                    vm.sendPcKey(PcKey.BRIGHTNESS_DOWN)
                }
                Key3D("Bright +", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                    vm.sendPcKey(PcKey.BRIGHTNESS_UP)
                }
            }
        }
    }
}
