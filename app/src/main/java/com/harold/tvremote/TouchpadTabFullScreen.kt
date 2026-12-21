package com.harold.tvremote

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Full-screen virtual mouse / trackpad for PC & Wi-Fi Input Remote. */
@Composable
fun TouchpadTabFullScreen(vm: RemoteViewModel) {
    val pcInput = vm.supportsPcInput
    val padShape = RoundedCornerShape(28.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ----- DPI + Drag Lock controls -----
        if (pcInput) {
            Card3D(cornerRadius = 20.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("DPI sensitivity", color = TextMain, fontSize = 15.sp)
                    Slider(
                        value = vm.dpi,
                        onValueChange = { vm.dpi = it },
                        valueRange = 0.5f..3.0f,
                        modifier = Modifier.weight(1f)
                    )
                    Text("${(vm.dpi * 100).roundToInt()}%", color = TextDim, fontSize = 14.sp, modifier = Modifier.width(44.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Drag lock (hold left button while moving)",
                        color = TextDim,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = vm.dragLock, onCheckedChange = { vm.toggleDragLock() })
                }
            }
        }

        // ----- Trackpad -----
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(450.dp)
                .clip(padShape)
                .background(Panel, padShape)
                .border(
                    width = if (vm.dragLock) 1.5.dp else 1.dp,
                    color = if (vm.dragLock) Accent else BorderSubtle,
                    shape = padShape
                )
                .pointerInput(true, pcInput) {
                    val scrollStep = 18.dp.toPx()
                    val touchSlop = 6.dp.toPx()
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downTime = System.currentTimeMillis()
                        val startPos = firstDown.position
                        var moved = false
                        var scrollAcc = 0f
                        var maxPointers = 1
                        var dragStarted = false

                        if (pcInput && vm.dragLock) {
                            vm.mouseDown(HidKeyMap.MOUSE_LEFT)
                            dragStarted = true
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size > maxPointers) maxPointers = pressed.size

                            if (pressed.size >= 2 && pcInput) {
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
                                    val ix = (dx * vm.dpi).roundToInt()
                                    val iy = (dy * vm.dpi).roundToInt()
                                    if (ix != 0 || iy != 0) {
                                        if (vm.dragLock) {
                                            vm.mouseDrag(HidKeyMap.MOUSE_LEFT, ix, iy)
                                        } else {
                                            vm.moveCursor(ix, iy)
                                        }
                                    }
                                }
                            }
                        }

                        if (dragStarted) {
                            vm.mouseUp()
                        } else if (!moved && maxPointers == 1) {
                            val elapsed = System.currentTimeMillis() - downTime
                            if (elapsed >= 450L) {
                                vm.mouseClick(HidKeyMap.MOUSE_RIGHT)
                            } else {
                                vm.mouseClick(HidKeyMap.MOUSE_LEFT)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "1 finger: move cursor · 2 fingers: scroll\nTap: Left click · Hold: Right click",
                color = TextDim,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
        }

        // ----- Mouse buttons -----
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            mouseBtn("Left click", Modifier.weight(1.2f)) {
                vm.mouseClick(HidKeyMap.MOUSE_LEFT)
            }
            mouseBtn("Middle", Modifier.weight(0.8f)) {
                vm.mouseClick(HidKeyMap.MOUSE_MIDDLE)
            }
            mouseBtn("Right click", Modifier.weight(1.2f)) {
                vm.mouseClick(HidKeyMap.MOUSE_RIGHT)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            scrollBtn("Scroll ▲", Modifier.weight(1f)) { vm.mouseScroll(2) }
            scrollBtn("Scroll ▼", Modifier.weight(1f)) { vm.mouseScroll(-2) }
        }

        // ----- Media / volume -----
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            mediaKey("Vol −", Modifier.weight(1f)) { vm.key(RemoteKey.VOL_DOWN) }
            mediaKey("Mute", Modifier.weight(1f)) { vm.key(RemoteKey.MUTE) }
            mediaKey("Vol +", Modifier.weight(1f)) { vm.key(RemoteKey.VOL_UP) }
        }
        if (pcInput) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                mediaKey("Bright −", Modifier.weight(1f)) { vm.sendPcKey(PcKey.BRIGHTNESS_DOWN) }
                mediaKey("Bright +", Modifier.weight(1f)) { vm.sendPcKey(PcKey.BRIGHTNESS_UP) }
            }
        }
    }
}

@Composable
private fun mouseBtn(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Key3D(
        label = label,
        modifier = modifier,
        faceHeight = 48.dp,
        fontSize = 13.sp,
        onClick = onClick
    )
}

@Composable
private fun scrollBtn(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Key3D(
        label = label,
        modifier = modifier,
        faceHeight = 48.dp,
        fontSize = 13.sp,
        onClick = onClick
    )
}

@Composable
private fun mediaKey(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Key3D(
        label = label,
        modifier = modifier,
        faceHeight = 48.dp,
        fontSize = 14.sp,
        onClick = onClick
    )
}
