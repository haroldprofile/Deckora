package com.harold.tvremote

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (vm.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TvTheme(darkTheme = darkTheme) {
                val view = LocalView.current
                val statusBarColor = BgTop.toArgb()
                val navBarColor = Panel.toArgb()
                if (!view.isInEditMode) {
                    SideEffect {
                        val activity = view.context as? Activity
                        if (activity != null) {
                            val window = activity.window
                            window.statusBarColor = statusBarColor
                            window.navigationBarColor = navBarColor
                            val controller = WindowCompat.getInsetsController(window, view)
                            controller.isAppearanceLightStatusBars = !darkTheme
                            controller.isAppearanceLightNavigationBars = !darkTheme
                        }
                    }
                }
                TvRemoteApp(vm)
            }
        }
    }
}

val LocalRotateUi180 = compositionLocalOf { false }

private val tabs = listOf(
    "Remote",
    "Devices",
    "Touchpad",
    "Keyboard",
    "Tools",
    "Settings"
)

@Composable
fun TvRemoteApp(vm: RemoteViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val view = LocalView.current

    val isFullScreen = vm.fullScreenMode != FullScreenMode.NONE

    SideEffect {
        val activity = view.context as? Activity
        if (activity == null) return@SideEffect
        val targetOrientation = when {
            vm.fullScreenMode == FullScreenMode.KEYBOARD -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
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
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(BgTop, BgBottom)))
            ) {
                Scaffold(
                    containerColor = Color.Transparent,
                    topBar = {
                        if (!isFullScreen) {
                            Column {
                                StatusBar(vm)
                                if (vm.notice.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 18.dp, vertical = 2.dp)
                                            .background(PanelElevated, RoundedCornerShape(14.dp))
                                            .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = vm.notice,
                                            color = Warn,
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                        }
                    },
                    bottomBar = {
                        if (!isFullScreen && vm.irSetupState == null) {
                            Column {
                                HorizontalDivider(thickness = 1.dp, color = BorderSubtle)
                                NavigationBar(containerColor = Panel) {
                                    tabs.forEachIndexed { index, label ->
                                        val selected = tab == index
                                        val iconTint = if (selected) Accent else TextDim
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { tab = index },
                                            icon = { NavTabIcon(index = index, tint = iconTint) },
                                            label = {
                                                Text(
                                                    text = label,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            colors = NavigationBarItemDefaults.colors(
                                                indicatorColor = Accent.copy(alpha = 0.28f),
                                                selectedIconColor = Accent,
                                                unselectedIconColor = TextDim,
                                                selectedTextColor = TextMain,
                                                unselectedTextColor = TextDim
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                ) { padding ->
                    if (vm.showPairing) PairingDialog(vm)
                    if (vm.showUpdateModal && (vm.updateInfo != null || vm.updatingApp)) {
                        UpdateModalDialog(vm)
                    }
                    Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                        when {
                            vm.fullScreenMode == FullScreenMode.KEYBOARD -> FullScreenKeyboardJoystick(vm)
                            vm.fullScreenMode == FullScreenMode.TOUCHPAD -> FullScreenTouchpad(vm)
                            vm.irSetupState != null -> IrSetupScreen(vm)
                            else -> when (tab) {
                                0 -> RemoteTab(vm)
                                1 -> MyDevicePanel(vm)
                                2 -> TouchpadTab(vm)
                                3 -> KeyboardTab(vm)
                                4 -> PcToolsTab(vm)
                                else -> SettingsTab(vm)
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
                    text = if (locked) "Updating TV Remote" else "Update available",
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
        modifier = Modifier.graphicsLayer { rotationZ = if (rotate180) 180f else 0f },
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
                        color = Danger,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.submitPairingCode(code) }) {
                Text("Pair", color = Accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = { vm.cancelPairing() }) {
                Text("Cancel", color = TextDim)
            }
        }
    )
}

@Composable
fun StatusBar(vm: RemoteViewModel) {
    val dot = when {
        vm.connected -> Good
        vm.status.startsWith("Failed") ||
            vm.status.startsWith("TV denied") ||
            vm.status.startsWith("No IR") ||
            vm.status == "IR mode required" -> Danger
        else -> Warn
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("TV Remote", color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.weight(1f))
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Brush.verticalGradient(listOf(PanelElevated, Panel)))
                .border(1.dp, RimHighlight, RoundedCornerShape(50))
                .clickable { vm.connect() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(10.dp).background(dot, CircleShape))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = vm.status,
                color = TextMain,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 190.dp)
            )
        }
    }
}

@Composable
private fun NavTabIcon(index: Int, tint: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        when (index) {
            0 -> {
                // Remote silhouette with power dot and D-pad cross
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
                // Saved devices / TV display with stand
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.16f),
                    size = Size(w * 0.80f, h * 0.54f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.50f, h * 0.84f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.84f), Offset(w * 0.72f, h * 0.84f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(color = tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.34f, h * 0.43f))
                drawCircle(color = tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.66f, h * 0.43f))
            }
            2 -> {
                // Trackpad with split bottom buttons and pointer cursor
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
            3 -> {
                // Keyboard frame with keys and spacebar
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.08f, h * 0.20f),
                    size = Size(w * 0.84f, h * 0.60f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = stroke
                )
                val dotR = 1.1.dp.toPx()
                for (col in 0..3) {
                    val x = w * (0.24f + col * 0.173f)
                    drawCircle(tint, dotR, Offset(x, h * 0.37f))
                    drawCircle(tint, dotR, Offset(x, h * 0.52f))
                }
                drawLine(tint, Offset(w * 0.28f, h * 0.66f), Offset(w * 0.72f, h * 0.66f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
            }
            4 -> {
                // Webcam lens + stand (PC Tools)
                val c = Offset(w * 0.50f, h * 0.42f)
                drawCircle(color = tint, radius = w * 0.30f, center = c, style = stroke)
                drawCircle(color = tint, radius = w * 0.12f, center = c)
                drawLine(tint, Offset(w * 0.50f, h * 0.72f), Offset(w * 0.50f, h * 0.86f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.86f), Offset(w * 0.72f, h * 0.86f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
            }
            else -> {
                // Settings cog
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
