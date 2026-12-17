package com.harold.tvremote

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: RemoteViewModel = viewModel()
            DeckoraTheme {
                val view = LocalView.current
                val statusBarColor = BgTop.toArgb()
                val navBarColor = NavBarGlass.toArgb()
                if (!view.isInEditMode) {
                    SideEffect {
                        val activity = view.context as? Activity
                        if (activity != null) {
                            val window = activity.window
                            window.statusBarColor = statusBarColor
                            window.navigationBarColor = navBarColor
                            val controller = WindowCompat.getInsetsController(window, view)
                            controller.isAppearanceLightStatusBars = false
                            controller.isAppearanceLightNavigationBars = false
                        }
                    }
                }
                TvRemoteApp(vm)
            }
        }
    }
}

val LocalRotateUi180 = compositionLocalOf { false }

internal val appTabs = listOf(
    "Remote",
    "Touchpad",
    "Apps",
    "Tools"
)

internal fun shouldShowGlobalStatusBar(tab: Int, isFullScreen: Boolean, irSetupOpen: Boolean): Boolean =
    !isFullScreen && !irSetupOpen && tab != 0

@Composable
fun TvRemoteApp(vm: RemoteViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var activeOverlay by rememberSaveable { mutableStateOf("") } // "", "devices", "settings"
    var touchpadSubMode by rememberSaveable { mutableStateOf(0) } // 0 = Touchpad, 1 = Keyboard
    var showQrScanner by remember { mutableStateOf(false) }
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    BackHandler(enabled = activeOverlay.isNotEmpty() && !showQrScanner && vm.irSetupState == null) {
        activeOverlay = ""
    }

    val isFullScreen = vm.fullScreenMode != FullScreenMode.NONE
    val landscapeFullScreen = isLandscapeFullScreenMode(vm.fullScreenMode)
    val landscapeRotate180 = isLandscapeRotation180Active(
        mode = vm.fullScreenMode,
        forceRotate180 = vm.forceRotate180,
        rotateUi180 = vm.rotateUi180
    )

    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.onAppForegrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SideEffect {
        val activity = view.context as? Activity
        if (activity == null) return@SideEffect
        val targetOrientation = when {
            landscapeFullScreen -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            vm.fullScreenMode == FullScreenMode.TOUCHPAD -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            vm.forceRotate180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            vm.rotateUi180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (activity.requestedOrientation != targetOrientation) {
            activity.requestedOrientation = targetOrientation
        }
        val controller = WindowCompat.getInsetsController(activity.window, view)
        if (isFullScreen) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    CompositionLocalProvider(LocalRotateUi180 provides false) {
        GlassScaffoldBackground {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    if (!isFullScreen) {
                        Column(modifier = Modifier.statusBarsPadding()) {
                            if (activeOverlay.isNotEmpty() && vm.irSetupState == null) {
                                OverlayTopBar(
                                    title = if (activeOverlay == "devices") "Devices & Radar" else "Settings",
                                    onBack = { activeOverlay = "" }
                                )
                            } else if (shouldShowGlobalStatusBar(tab, isFullScreen, vm.irSetupState != null)) {
                                StatusBar(
                                    vm = vm,
                                    tabTitle = appTabs.getOrElse(tab) { "Deckora" },
                                    onSwitchDevice = { activeOverlay = "devices" },
                                    onOpenSettings = { activeOverlay = "settings" }
                                )
                            }
                            if (vm.notice.isNotEmpty()) {
                                val noticeShape = RoundedCornerShape(14.dp)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 4.dp)
                                        .background(
                                            Brush.verticalGradient(listOf(GlassSurfaceElevated, Panel)),
                                            noticeShape
                                        )
                                        .border(1.dp, Warn.copy(alpha = 0.50f), noticeShape)
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = vm.notice,
                                        color = Warn,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                },
                bottomBar = {
                    if (!isFullScreen && vm.irSetupState == null && activeOverlay.isEmpty()) {
                        GlassFloatingNavBar(
                            tabs = appTabs,
                            selectedIndex = tab,
                            onSelect = { tab = it }
                        ) { index, tint ->
                            NavTabIcon(index = index, tint = tint)
                        }
                    }
                }
            ) { padding ->
                if (vm.showPairing) PairingDialog(vm)
                if (vm.showUpdateModal && (vm.updateInfo != null || vm.updatingApp)) {
                    UpdateModalDialog(vm)
                }
                if (showQrScanner) {
                    QrScannerOverlay(
                        onParsed = { payload ->
                            showQrScanner = false
                            vm.applyPairingQrPayload(payload)
                        },
                        onDismiss = { showQrScanner = false }
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize()
                        .then(
                            if (landscapeRotate180) {
                                Modifier.graphicsLayer { rotationZ = 180f }
                            } else {
                                Modifier
                            }
                        )
                ) {
                    when {
                        vm.fullScreenMode == FullScreenMode.KEYBOARD -> FullScreenKeyboardJoystick(vm)
                        vm.fullScreenMode == FullScreenMode.KEYBOARD_TOUCHPAD -> FullScreenKeyboardTouchpad(vm)
                        vm.fullScreenMode == FullScreenMode.TOUCHPAD -> FullScreenTouchpad(vm)
                        vm.irSetupState != null -> IrSetupScreen(vm)
                        activeOverlay == "devices" -> MyDevicePanel(
                            vm = vm,
                            onScanPcQr = { showQrScanner = true }
                        )
                        activeOverlay == "settings" -> SettingsTab(vm)
                        else -> when (tab) {
                            0 -> RemoteTab(
                                vm = vm,
                                onOpenDevices = { activeOverlay = "devices" },
                                onOpenSettings = { activeOverlay = "settings" },
                                onOpenTools = { tab = 3 },
                                onOpenKeyboard = {
                                    touchpadSubMode = 1
                                    tab = 1
                                },
                                onScanPcQr = { showQrScanner = true }
                            )
                            1 -> Column(modifier = Modifier.fillMaxSize()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Key3D(
                                        label = "Touchpad",
                                        modifier = Modifier.weight(1f),
                                        base = if (touchpadSubMode == 0) Accent else KeyBase,
                                        faceHeight = 48.dp,
                                        fontSize = 13.sp
                                    ) { touchpadSubMode = 0 }
                                    Key3D(
                                        label = "Keyboard",
                                        modifier = Modifier.weight(1f),
                                        base = if (touchpadSubMode == 1) Accent else KeyBase,
                                        faceHeight = 48.dp,
                                        fontSize = 13.sp
                                    ) { touchpadSubMode = 1 }
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    if (touchpadSubMode == 0) TouchpadTab(vm) else KeyboardTab(vm)
                                }
                            }
                            2 -> AppsTab(
                                vm = vm,
                                onOpenSettings = { activeOverlay = "settings" },
                                onOpenDevices = { activeOverlay = "devices" }
                            )
                            else -> PcToolsTab(vm)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UpdateModalDialog(vm: RemoteViewModel) {
    val info = vm.updateInfo
    val locked = vm.updatingApp
    AlertDialog(
        onDismissRequest = { if (!locked) vm.dismissUpdateModal() },
        modifier = Modifier.border(1.dp, GlassBorder, RoundedCornerShape(26.dp)),
        properties = DialogProperties(
            dismissOnBackPress = !locked,
            dismissOnClickOutside = !locked
        ),
        containerColor = PanelElevated,
        shape = RoundedCornerShape(26.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (locked) "Updating Deckora" else "Update available",
                    color = TextMain,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp
                )
                if (info != null) {
                    Badge3D(text = "v${info.version}", tone = Accent)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (locked) {
                    UpdateProgressIndicator(vm.updateText)
                    Text(
                        text = "Please wait while the update downloads. This window stays locked until the installer opens.",
                        color = TextDim,
                        fontSize = 13.sp
                    )
                } else {
                    Text(
                        text = "Version ${info?.version.orEmpty()} is ready to install (you have ${vm.currentVersion()}).",
                        color = TextMain,
                        fontSize = 14.sp
                    )
                    if (!info?.notes.isNullOrBlank()) {
                        Text(
                            text = info!!.notes.take(400),
                            color = TextDim,
                            fontSize = 12.sp
                        )
                    }
                    if (vm.updateText.startsWith("Update failed") || vm.updateText.startsWith("Allow installs")) {
                        Text(
                            text = vm.updateText,
                            color = Warn,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!locked && info != null) {
                Key3D(
                    label = "Update now",
                    modifier = Modifier.width(132.dp),
                    base = Accent,
                    faceHeight = 42.dp,
                    fontSize = 14.sp
                ) { vm.installUpdate() }
            }
        },
        dismissButton = {
            if (!locked) {
                TextButton(onClick = { vm.dismissUpdateModal() }) {
                    Text("Later", color = TextDim)
                }
            }
        }
    )
}

@Composable
fun PairingDialog(vm: RemoteViewModel) {
    var code by remember { mutableStateOf("") }
    val rotate180 = LocalRotateUi180.current
    AlertDialog(
        onDismissRequest = { vm.cancelPairing() },
        modifier = Modifier
            .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
            .border(1.dp, GlassBorder, RoundedCornerShape(24.dp)),
        containerColor = PanelElevated,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Pair with the TV", color = TextMain, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("Type the 6-character code now shown on the TV screen.", color = TextDim, fontSize = 14.sp)
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.take(6).uppercase() },
                    singleLine = true,
                    label = { Text("Code") },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                )
                if (vm.pairingError.isNotEmpty()) {
                    Text(
                        text = vm.pairingError,
                        color = DangerText,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        },
        confirmButton = {
            Key3D(
                label = "Pair",
                modifier = Modifier.width(96.dp),
                base = Accent,
                faceHeight = 38.dp,
                fontSize = 13.sp
            ) { vm.submitPairingCode(code) }
        },
        dismissButton = {
            TextButton(onClick = { vm.cancelPairing() }) {
                Text("Cancel", color = TextDim)
            }
        }
    )
}

@Composable
private fun OverlayTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Key3D(
            label = "← Back",
            modifier = Modifier.width(96.dp),
            base = KeyBase,
            faceHeight = 48.dp,
            fontSize = 13.sp,
            onClick = onBack
        )
        Text(
            text = title,
            color = TextMain,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun StatusBar(
    vm: RemoteViewModel,
    tabTitle: String = "Deckora",
    onSwitchDevice: () -> Unit = { vm.connect() },
    onOpenSettings: () -> Unit = {}
) {
    val dot = when {
        vm.connected -> Good
        vm.status.startsWith("Failed") ||
            vm.status.startsWith("TV denied") ||
            vm.status.startsWith("No IR") ||
            vm.status == "IR mode required" -> Danger
        else -> Warn
    }
    val deviceChipTitle = when (vm.connectionMode) {
        ConnectionMode.WIFI -> "${vm.brand.label} · Wi-Fi"
        ConnectionMode.WIFI_INPUT -> "${vm.wifiInputTarget.label} · ${vm.wifiInputTransport.label}"
        ConnectionMode.BLUETOOTH -> "Bluetooth HID"
        ConnectionMode.IR -> vm.selectedCustomIrRemote?.name ?: "${vm.irProfile.brand} · IR"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(tabTitle, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.weight(1f))
        GlassPillSelector(
            title = deviceChipTitle,
            subtitle = vm.status,
            statusColor = dot,
            onClick = onSwitchDevice
        )
        GlassCircleButton(
            onClick = onOpenSettings,
            size = 48.dp,
            glowColor = SecondaryAccent,
            contentDescription = "Settings"
        ) { tint ->
            NavTabIcon(index = 99, tint = tint)
        }
    }
}

@Composable
private fun NavTabIcon(index: Int, tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        when (index) {
            0 -> {
                // Remote
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.23f, h * 0.08f),
                    size = Size(w * 0.54f, h * 0.84f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    style = stroke
                )
                drawCircle(color = tint, radius = 1.4.dp.toPx(), center = Offset(w * 0.50f, h * 0.25f))
                drawLine(tint, Offset(w * 0.36f, h * 0.54f), Offset(w * 0.64f, h * 0.54f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.50f, h * 0.68f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
            }
            1 -> {
                // Touchpad
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.14f),
                    size = Size(w * 0.80f, h * 0.72f),
                    cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.10f, h * 0.66f), Offset(w * 0.90f, h * 0.66f), strokeWidth = 1.5.dp.toPx())
                drawLine(tint, Offset(w * 0.50f, h * 0.66f), Offset(w * 0.50f, h * 0.86f), strokeWidth = 1.5.dp.toPx())
                val cursor = Path().apply {
                    moveTo(w * 0.36f, h * 0.25f)
                    lineTo(w * 0.36f, h * 0.54f)
                    lineTo(w * 0.45f, h * 0.47f)
                    lineTo(w * 0.55f, h * 0.57f)
                    lineTo(w * 0.61f, h * 0.51f)
                    lineTo(w * 0.51f, h * 0.41f)
                    lineTo(w * 0.60f, h * 0.39f)
                    close()
                }
                drawPath(path = cursor, color = tint)
            }
            2 -> {
                // Apps (2x2 rounded grid)
                val cell = w * 0.34f
                val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                drawRoundRect(tint, Offset(w * 0.10f, h * 0.10f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.10f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.10f, h * 0.56f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.56f), Size(cell, cell), r, style = stroke)
            }
            3 -> {
                // Tools (webcam / hub lens)
                val c = Offset(w * 0.50f, h * 0.42f)
                drawCircle(color = tint, radius = w * 0.30f, center = c, style = stroke)
                drawCircle(color = tint, radius = w * 0.12f, center = c)
                drawLine(tint, Offset(w * 0.50f, h * 0.72f), Offset(w * 0.50f, h * 0.86f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.86f), Offset(w * 0.72f, h * 0.86f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
            }
            else -> {
                // Settings gear
                val c = Offset(w * 0.5f, h * 0.5f)
                drawCircle(color = tint, radius = w * 0.14f, center = c, style = stroke)
                drawCircle(color = tint, radius = w * 0.32f, center = c, style = stroke)
                for (i in 0 until 8) {
                    val angle = i * (Math.PI / 4.0)
                    val sx = (c.x + Math.cos(angle) * (w * 0.31f)).toFloat()
                    val sy = (c.y + Math.sin(angle) * (w * 0.31f)).toFloat()
                    val ex = (c.x + Math.cos(angle) * (w * 0.42f)).toFloat()
                    val ey = (c.y + Math.sin(angle) * (w * 0.42f)).toFloat()
                    drawLine(tint, Offset(sx, sy), Offset(ex, ey), strokeWidth = 2.0.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
    }
}
