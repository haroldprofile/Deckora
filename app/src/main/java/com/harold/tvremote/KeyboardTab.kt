package com.harold.tvremote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun KeyboardTab(vm: RemoteViewModel) {
    var text by remember { mutableStateOf("") }
    var liveTyping by remember { mutableStateOf(false) }
    val pcInput = vm.supportsPcInput

    val shiftOn = (vm.activeModifierBits and HidKeyMap.SHIFT) != 0
    val ctrlOn = (vm.activeModifierBits and HidKeyMap.CTRL) != 0
    val altOn = (vm.activeModifierBits and HidKeyMap.ALT) != 0
    val winOn = (vm.activeModifierBits and HidKeyMap.META) != 0
    val fnOn = vm.fnLayer

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ----- Full-screen Keyboard launchers (Joystick & Touchpad) -----
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Key3D(
                label = "Full screen: Keyboard + Joystick",
                modifier = Modifier.fillMaxWidth(),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 14.sp
            ) {
                vm.setFullScreen(FullScreenMode.KEYBOARD)
            }
            Key3D(
                label = "Full screen: Keyboard + Touchpad",
                modifier = Modifier.fillMaxWidth(),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 14.sp
            ) {
                vm.setFullScreen(FullScreenMode.KEYBOARD_TOUCHPAD)
            }
        }

        // ----- Text input panel -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Text(
                if (pcInput) {
                    "Type directly to your paired PC, laptop, or Android target over Wi-Fi, Wi-Fi Direct, or Bluetooth. Turn on Live typing to send each keystroke immediately."
                } else {
                    "Open a search box on the TV so its keyboard shows, then type here and send."
                },
                color = TextDim,
                fontSize = 13.sp
            )
            OutlinedTextField(
                value = text,
                onValueChange = { next ->
                    if (pcInput && liveTyping) {
                        if (next.length > text.length && next.startsWith(text)) {
                            val added = next.substring(text.length)
                            if (added.isNotEmpty()) vm.sendText(added)
                        } else if (next.length + 1 == text.length && text.startsWith(next)) {
                            vm.sendPcKey(PcKey.BACKSPACE)
                        }
                    }
                    text = next
                },
                label = { Text(if (pcInput) "Text for PC / Android target" else "Text for the TV") },
                modifier = Modifier.fillMaxWidth()
            )
            if (pcInput) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Live typing (send each character as you type)",
                        color = TextDim,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = liveTyping, onCheckedChange = { liveTyping = it })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Key3D("Send text", Modifier.weight(1f), base = Accent) {
                    if (text.isNotEmpty()) vm.sendText(text)
                }
                Key3D("Clear", Modifier.weight(1f)) { text = "" }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Key3D("Enter", Modifier.weight(1f)) { vm.key(RemoteKey.ENTER) }
                Key3D("Back", Modifier.weight(1f)) { vm.key(RemoteKey.BACK) }
            }
        }

        if (pcInput) {
            // ----- Modifier toggles (latching) -----
            Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                Text("Modifier keys (tap to hold / latch)", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    modifierKey("Shift", shiftOn) { vm.toggleModifier(PcKey.SHIFT) }
                    modifierKey("Ctrl", ctrlOn) { vm.toggleModifier(PcKey.CTRL) }
                    modifierKey("Alt", altOn) { vm.toggleModifier(PcKey.ALT) }
                    modifierKey("Win", winOn) { vm.toggleModifier(PcKey.WIN) }
                    modifierKey("Fn", fnOn) { vm.toggleFnLayer() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Key3D("Release All", Modifier.weight(1f), base = Danger, faceHeight = 48.dp, fontSize = 13.sp) {
                        vm.releaseAllModifiers()
                        if (vm.fnLayer) vm.toggleFnLayer()
                    }
                    Text(
                        "Latched modifiers stay held until toggled off. Fn switches top row to F1–F12 & brightness.",
                        color = TextDim,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f).align(Alignment.CenterVertically)
                    )
                }
            }

            // ----- Compact QWERTY keyboard -----
            Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                Text(
                    if (fnOn) "QWERTY keyboard (Fn active)" else "QWERTY keyboard",
                    color = TextMain,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (fnOn) {
                    keyRow(listOf("F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "⌫")) { key ->
                        if (key == "⌫") vm.sendPcKey(PcKey.BACKSPACE)
                        else vm.sendPcKey(PcKey.valueOf(key))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Key3D("F11", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) { vm.sendPcKey(PcKey.F11) }
                        Key3D("F12", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) { vm.sendPcKey(PcKey.F12) }
                        Key3D("☀−", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) { vm.sendPcKey(PcKey.BRIGHTNESS_DOWN) }
                        Key3D("☀+", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) { vm.sendPcKey(PcKey.BRIGHTNESS_UP) }
                        Key3D("Vol−", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) { vm.key(RemoteKey.VOL_DOWN) }
                        Key3D("Vol+", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) { vm.key(RemoteKey.VOL_UP) }
                    }
                } else {
                    keyRow(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "⌫")) { key ->
                        if (key == "⌫") vm.sendPcKey(PcKey.BACKSPACE) else vm.sendChar(key.first())
                    }
                }
                keyRow(listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")) { key ->
                    vm.sendChar(if (shiftOn) key.first() else key.lowercase().first())
                }
                keyRow(listOf("A", "S", "D", "F", "G", "H", "J", "K", "L", "↵")) { key ->
                    if (key == "↵") vm.key(RemoteKey.ENTER)
                    else vm.sendChar(if (shiftOn) key.first() else key.lowercase().first())
                }
                keyRow(listOf("⇧", "Z", "X", "C", "V", "B", "N", "M", ".", "/")) { key ->
                    if (key == "⇧") vm.toggleModifier(PcKey.SHIFT)
                    else vm.sendChar(if (shiftOn) key.first() else key.lowercase().first())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Key3D("Tab", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 12.sp) { vm.sendPcKey(PcKey.TAB) }
                    Key3D("Space", Modifier.weight(3f), faceHeight = 40.dp, fontSize = 12.sp) { vm.sendChar(' ') }
                    Key3D("Esc", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 12.sp) { vm.sendPcKey(PcKey.ESCAPE) }
                }
            }

            // ----- Shortcuts grid -----
            Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                Text("Keyboard shortcuts", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                shortcutRow(vm, listOf(PcKey.CTRL_C, PcKey.CTRL_V, PcKey.CTRL_X, PcKey.CTRL_A))
                shortcutRow(vm, listOf(PcKey.CTRL_Z, PcKey.CTRL_S, PcKey.CTRL_P, PcKey.CTRL_F))
                shortcutRow(vm, listOf(PcKey.ALT_TAB, PcKey.WIN_D, PcKey.WIN_L, PcKey.WIN_E))
                shortcutRow(vm, listOf(PcKey.WIN_SHIFT_S, PcKey.PAGE_UP, PcKey.PAGE_DOWN, PcKey.DELETE))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Key3D("Bright −", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                        vm.sendPcKey(PcKey.BRIGHTNESS_DOWN)
                    }
                    Key3D("Bright +", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                        vm.sendPcKey(PcKey.BRIGHTNESS_UP)
                    }
                    Key3D("Vol −", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                        vm.key(RemoteKey.VOL_DOWN)
                    }
                    Key3D("Vol +", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                        vm.key(RemoteKey.VOL_UP)
                    }
                }
            }
        }

        // ----- Number pad -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Text("Number pad", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("", "0", "")
            )
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { digit ->
                        if (digit.isEmpty()) {
                            Spacer(modifier = Modifier.weight(1f))
                        } else {
                            Key3D(digit, Modifier.weight(1f), faceHeight = 46.dp, fontSize = 20.sp) {
                                vm.key(RemoteKey.valueOf("DIGIT_$digit"))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-screen landscape Keyboard + Smooth 3D Joystick + Mouse Click & Scroll mode.
 */
@Composable
fun FullScreenKeyboardJoystick(vm: RemoteViewModel) {
    val pcInput = vm.supportsPcInput

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // ----- Top deck: Exit + Mode switcher + Volume + Mouse buttons + Smooth 3D Joystick + Scroll rail -----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(86.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Key3D(
                        label = "← Exit",
                        modifier = Modifier.width(74.dp),
                        base = Danger,
                        faceHeight = 32.dp,
                        shape = RoundedCornerShape(10.dp),
                        fontSize = 11.sp
                    ) { vm.setFullScreen(FullScreenMode.NONE) }
                    FullScreenModeSwitcherPill(
                        currentMode = FullScreenMode.KEYBOARD,
                        onSelectMode = { vm.setFullScreen(it) }
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Key3D("Vol −", Modifier.width(52.dp), faceHeight = 30.dp, shape = RoundedCornerShape(9.dp), fontSize = 10.sp) {
                        vm.key(RemoteKey.VOL_DOWN)
                    }
                    Key3D("Mute", Modifier.width(48.dp), faceHeight = 30.dp, shape = RoundedCornerShape(9.dp), fontSize = 10.sp) {
                        vm.key(RemoteKey.MUTE)
                    }
                    Key3D("Vol +", Modifier.width(52.dp), faceHeight = 30.dp, shape = RoundedCornerShape(9.dp), fontSize = 10.sp) {
                        vm.key(RemoteKey.VOL_UP)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Key3D(
                        label = "Left click",
                        modifier = Modifier.weight(1.3f),
                        faceHeight = 36.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 11.sp
                    ) {
                        if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_LEFT) else vm.key(RemoteKey.OK)
                    }
                    Key3D(
                        label = "Middle",
                        modifier = Modifier.weight(0.8f),
                        faceHeight = 36.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 11.sp
                    ) {
                        if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_MIDDLE) else vm.key(RemoteKey.MENU)
                    }
                    Key3D(
                        label = "Right click",
                        modifier = Modifier.weight(1.3f),
                        faceHeight = 36.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 11.sp
                    ) {
                        if (pcInput) vm.mouseClick(HidKeyMap.MOUSE_RIGHT) else vm.key(RemoteKey.BACK)
                    }
                }
            }

            AnalogJoystick3D(
                modifier = Modifier.size(82.dp),
                onDelta = { dx, dy ->
                    vm.moveCursor(dx, dy)
                }
            )

            ScrollRail3D(
                modifier = Modifier
                    .width(34.dp)
                    .fillMaxHeight(),
                onScroll = { delta ->
                    if (pcInput) vm.mouseScroll(delta)
                    else vm.key(if (delta > 0) RemoteKey.UP else RemoteKey.DOWN)
                }
            )
        }

        // ----- Shared Full 6-Row Landscape Keyboard -----
        FullLandscapeKeyboardGrid(
            vm = vm,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
    }
}

/**
 * Compact glassmorphic `[Joystick | Touchpad]` segmented mode switcher for full-screen landscape modes.
 */
@Composable
internal fun FullScreenModeSwitcherPill(
    currentMode: FullScreenMode,
    onSelectMode: (FullScreenMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val pillShape = RoundedCornerShape(50)
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    Row(
        modifier = modifier
            .height(36.dp)
            .clip(pillShape)
            .background(PanelElevated, pillShape)
            .border(1.dp, BorderSubtle, pillShape)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val options = listOf(
            "Joystick" to FullScreenMode.KEYBOARD,
            "Touchpad" to FullScreenMode.KEYBOARD_TOUCHPAD
        )
        options.forEach { (label, mode) ->
            val selected = currentMode == mode
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(pillShape)
                    .then(
                        if (selected) {
                            Modifier.background(palette.accent, pillShape)
                        } else {
                            Modifier
                        }
                    )
                    .clickable(role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        Haptics.vibrateTap(context)
                        onSelectMode(mode)
                    }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (selected) palette.onAccent else palette.textMain,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Shared 6-row landscape QWERTY + Esc/F1–F12 + Modifiers keyboard grid used by both
 * [FullScreenKeyboardJoystick] and [FullScreenKeyboardTouchpad].
 */
@Composable
fun FullLandscapeKeyboardGrid(
    vm: RemoteViewModel,
    modifier: Modifier = Modifier
) {
    var capsOn by remember { mutableStateOf(false) }
    val pcInput = vm.supportsPcInput
    val shiftOn = (vm.activeModifierBits and HidKeyMap.SHIFT) != 0
    val ctrlOn = (vm.activeModifierBits and HidKeyMap.CTRL) != 0
    val altOn = (vm.activeModifierBits and HidKeyMap.ALT) != 0
    val winOn = (vm.activeModifierBits and HidKeyMap.META) != 0
    val upper = shiftOn xor capsOn

    fun sendLetterOrSymbol(normal: Char, shifted: Char = normal.uppercaseChar()) {
        val c = if (normal.isLetter()) {
            if (upper) normal.uppercaseChar() else normal.lowercaseChar()
        } else {
            if (shiftOn) shifted else normal
        }
        if (pcInput) vm.sendChar(c) else vm.sendText(c.toString())
    }

    Column(
        modifier = modifier.clipToBounds(),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.weight(0.85f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            FullKey("Esc", 1.1f, base = KeyBase) { vm.sendPcKey(PcKey.ESCAPE) }
            (1..12).forEach { f ->
                FullKey("F$f", 1f) { vm.sendPcKey(PcKey.valueOf("F$f")) }
            }
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            val nums = listOf(
                '`' to '~', '1' to '!', '2' to '@', '3' to '#', '4' to '$',
                '5' to '%', '6' to '^', '7' to '&', '8' to '*', '9' to '(',
                '0' to ')', '-' to '_', '=' to '+'
            )
            nums.forEach { (n, s) ->
                FullKey(if (shiftOn) s.toString() else n.toString(), 1f) { sendLetterOrSymbol(n, s) }
            }
            FullKey("Bksp", 1.7f, base = KeyBase) { vm.sendPcKey(PcKey.BACKSPACE) }
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            FullKey("Tab", 1.4f) { vm.sendPcKey(PcKey.TAB) }
            "QWERTYUIOP".forEach { ch ->
                FullKey(if (upper) ch.toString() else ch.lowercase(), 1f) { sendLetterOrSymbol(ch) }
            }
            FullKey(if (shiftOn) "{" else "[", 1f) { sendLetterOrSymbol('[', '{') }
            FullKey(if (shiftOn) "}" else "]", 1f) { sendLetterOrSymbol(']', '}') }
            FullKey(if (shiftOn) "|" else "\\", 1.2f) { sendLetterOrSymbol('\\', '|') }
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            FullKey("Caps", 1.6f, base = if (capsOn) Accent else KeyBase) {
                capsOn = !capsOn
                if (pcInput) vm.sendPcKey(PcKey.CAPS_LOCK)
            }
            "ASDFGHJKL".forEach { ch ->
                FullKey(if (upper) ch.toString() else ch.lowercase(), 1f) { sendLetterOrSymbol(ch) }
            }
            FullKey(if (shiftOn) ":" else ";", 1f) { sendLetterOrSymbol(';', ':') }
            FullKey(if (shiftOn) "\"" else "'", 1f) { sendLetterOrSymbol('\'', '"') }
            FullKey("Enter", 1.9f, base = Accent) { vm.key(RemoteKey.ENTER) }
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            FullKey("Shift", 1.9f, base = if (shiftOn) Accent else KeyBase) { vm.toggleModifier(PcKey.SHIFT) }
            "ZXCVBNM".forEach { ch ->
                FullKey(if (upper) ch.toString() else ch.lowercase(), 1f) { sendLetterOrSymbol(ch) }
            }
            FullKey(if (shiftOn) "<" else ",", 1f) { sendLetterOrSymbol(',', '<') }
            FullKey(if (shiftOn) ">" else ".", 1f) { sendLetterOrSymbol('.', '>') }
            FullKey(if (shiftOn) "?" else "/", 1f) { sendLetterOrSymbol('/', '?') }
            FullKey("Shift", 1.9f, base = if (shiftOn) Accent else KeyBase) { vm.toggleModifier(PcKey.SHIFT) }
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            FullKey("Ctrl", 1.2f, base = if (ctrlOn) Accent else KeyBase) { vm.toggleModifier(PcKey.CTRL) }
            FullKey("Win", 1.1f, base = if (winOn) Accent else KeyBase) { vm.toggleModifier(PcKey.WIN) }
            FullKey("Alt", 1.1f, base = if (altOn) Accent else KeyBase) { vm.toggleModifier(PcKey.ALT) }
            FullKey("Space", 4.6f) { sendLetterOrSymbol(' ', ' ') }
            FullKey("Alt", 1.1f, base = if (altOn) Accent else KeyBase) { vm.toggleModifier(PcKey.ALT) }
            FullKey("Win", 1.1f, base = if (winOn) Accent else KeyBase) { vm.toggleModifier(PcKey.WIN) }
            FullKey("Menu", 1.1f) { vm.sendPcKey(PcKey.MENU_KEY) }
            FullKey("Ctrl", 1.2f, base = if (ctrlOn) Accent else KeyBase) { vm.toggleModifier(PcKey.CTRL) }
        }
    }
}

@Composable
private fun RowScope.FullKey(
    label: String,
    weight: Float,
    base: Color = Color.Unspecified,
    onClick: () -> Unit
) {
    Key3D(
        label = label,
        modifier = Modifier
            .weight(weight)
            .fillMaxHeight(),
        base = base,
        faceHeight = 32.dp,
        shape = RoundedCornerShape(8.dp),
        fontSize = if (label.length <= 2) 11.sp else 9.sp,
        onClick = onClick
    )
}

@Composable
private fun AnalogJoystick3D(
    modifier: Modifier = Modifier,
    onDelta: (Int, Int) -> Unit
) {
    var knobOffset by remember { mutableStateOf(Offset.Zero) }
    var active by remember { mutableStateOf(false) }

    LaunchedEffect(active) {
        while (active) {
            val dx = (knobOffset.x * 0.42f).roundToInt()
            val dy = (knobOffset.y * 0.42f).roundToInt()
            if (dx != 0 || dy != 0) onDelta(dx, dy)
            delay(28L)
        }
    }

    val ringColor = Accent
    val wellFill = Panel
    val shadowTone = DepthShadow

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(wellFill, CircleShape)
            .border(1.5.dp, if (active) ringColor else BorderSubtle, CircleShape)
            .pointerInput(Unit) {
                val maxRadius = (minOf(size.width, size.height) * 0.34f).coerceAtLeast(12f)
                detectDragGestures(
                    onDragStart = { active = true },
                    onDragEnd = {
                        active = false
                        knobOffset = Offset.Zero
                    },
                    onDragCancel = {
                        active = false
                        knobOffset = Offset.Zero
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val raw = knobOffset + dragAmount
                        val dist = hypot(raw.x, raw.y)
                        knobOffset = if (dist > maxRadius && dist > 0f) {
                            Offset(raw.x * (maxRadius / dist), raw.y * (maxRadius / dist))
                        } else {
                            raw
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val knobCenter = center + knobOffset
            val knobRadius = size.minDimension * 0.24f
            drawCircle(
                color = ringColor.copy(alpha = 0.30f),
                radius = size.minDimension * 0.38f,
                center = center,
                style = Stroke(width = 1.5.dp.toPx())
            )
            drawCircle(
                color = shadowTone.copy(alpha = 0.35f),
                radius = knobRadius,
                center = knobCenter + Offset(0f, 2.dp.toPx())
            )
            drawCircle(
                color = ringColor,
                radius = knobRadius,
                center = knobCenter
            )
        }
    }
}

@Composable
private fun ScrollRail3D(
    modifier: Modifier = Modifier,
    onScroll: (Int) -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(PanelElevated, shape)
            .border(1.dp, BorderSubtle, shape)
            .pointerInput(Unit) {
                val step = 16.dp.toPx()
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var acc = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.firstOrNull { it.pressed } ?: break
                        val dy = pressed.position.y - pressed.previousPosition.y
                        pressed.consume()
                        acc += dy
                        while (acc > step) {
                            onScroll(1)
                            acc -= step
                        }
                        while (acc < -step) {
                            onScroll(-1)
                            acc += step
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text("⇅", color = AccentText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RowScope.modifierKey(
    label: String,
    isOn: Boolean,
    onClick: () -> Unit
) {
    Key3D(
        label = label,
        modifier = Modifier.weight(1f),
        base = if (isOn) Accent else KeyBase,
        faceHeight = 42.dp,
        fontSize = 13.sp,
        onClick = onClick
    )
}

@Composable
private fun keyRow(
    keys: List<String>,
    onKey: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        keys.forEach { key ->
            Key3D(
                label = key,
                modifier = Modifier.weight(1f),
                faceHeight = 40.dp,
                shape = RoundedCornerShape(10.dp),
                fontSize = 12.sp,
                onClick = { onKey(key) }
            )
        }
    }
}

@Composable
private fun shortcutRow(vm: RemoteViewModel, keys: List<PcKey>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        keys.forEach { k ->
            Key3D(
                k.label,
                Modifier.weight(1f),
                base = Accent,
                faceHeight = 40.dp,
                fontSize = 12.sp,
                onClick = { vm.sendPcKey(k) }
            )
        }
    }
}
