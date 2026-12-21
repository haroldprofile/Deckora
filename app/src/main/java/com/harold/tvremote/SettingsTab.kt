package com.harold.tvremote

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@Composable
fun SettingsTab(vm: RemoteViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showRotationAppsExpanded by rememberSaveable { mutableStateOf(false) }
    var showWifiInputExpanded by rememberSaveable { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var canWrite by remember { mutableStateOf(ForceRotateAccessibilityService.canWriteSettings(context)) }
    var serviceOn by remember { mutableStateOf(ForceRotateAccessibilityService.isEnabled(context)) }
    val remoteEndpoint by vm.wifiInputRemoteEndpoint.collectAsState()
    val autoReconnectOnUnlock by vm.autoReconnectOnUnlock.collectAsState()

    LaunchedEffect(Unit) {
        vm.refreshInviteConnectivity()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshInviteConnectivity()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showPicker) {
        ForceRotateAppPickerDialog(
            vm = vm,
            onDismiss = { showPicker = false }
        )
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // ----- APPEARANCE (Global Theme: System / Light / Dark) -----
        GlassSettingsGroup("APPEARANCE") {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Theme",
                    color = TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.values().forEach { mode ->
                        val selected = vm.themeMode == mode
                        Key3D(
                            label = mode.label,
                            modifier = Modifier.weight(1f),
                            base = if (selected) Accent else PanelElevated,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            vm.selectThemeMode(mode)
                        }
                    }
                }
                Text(
                    text = when (vm.themeMode) {
                        ThemeMode.SYSTEM -> "Follows your Android system light or dark theme automatically."
                        ThemeMode.LIGHT -> "Always uses Deckora Light theme."
                        ThemeMode.DARK -> "Always uses Deckora Dark theme."
                    },
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
        }

        // ----- CONNECTION (Grouped settings) -----
        GlassSettingsGroup("CONNECTION") {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConnectionMode.values().forEach { mode ->
                        Key3D(
                            label = mode.label,
                            modifier = Modifier.weight(1f),
                            base = if (vm.connectionMode == mode) Accent else KeyBase,
                            faceHeight = 44.dp,
                            fontSize = 11.sp
                        ) {
                            vm.selectMode(mode)
                        }
                    }
                }
                Text(
                    when (vm.connectionMode) {
                        ConnectionMode.WIFI -> "Wi-Fi TV control for Samsung Tizen and Android / Google TV."
                        ConnectionMode.WIFI_INPUT -> "Wi-Fi & Wi-Fi Direct keyboard/mouse control for PCs and Android devices."
                        ConnectionMode.BLUETOOTH -> "Backup HID keyboard & mouse mode when Wi-Fi is unavailable."
                        ConnectionMode.IR -> "Built-in or USB OTG IR emitter for TVs and household appliances."
                    },
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
        }

        when (vm.connectionMode) {
            ConnectionMode.WIFI -> WifiSections(vm)
            ConnectionMode.WIFI_INPUT -> WifiInputSection(vm, onScanPcQr = { showQrScanner = true })
            ConnectionMode.BLUETOOTH -> BluetoothSection(vm)
            ConnectionMode.IR -> IrSections(vm)
        }

        // ----- R2: Collapsible Paired & Available Devices + Auto-BT-Enable Scan -----
        SettingsDeviceListsSection(vm)

        // ----- R7: PC Companion Cross-Network & Auto-Reconnect -----
        GlassSettingsGroup("PC COMPANION & RECONNECT") {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Key3D(
                    label = "Scan PC QR (LAN / Cross-Network)",
                    modifier = Modifier.fillMaxWidth(),
                    base = Accent,
                    faceHeight = 44.dp,
                    fontSize = 13.sp
                ) { showQrScanner = true }

                OutlinedTextField(
                    value = remoteEndpoint,
                    onValueChange = { vm.setWifiInputRemoteEndpoint(it) },
                    label = { Text("Remote Endpoint (wss:// / ws:// / tcp://)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Optional cross-network fallback used automatically when LAN IP is unreachable or blank (no account required).",
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
            GlassSettingsDivider()
            GlassSettingsRow(
                title = "Auto-reconnect on unlock",
                subtitle = "Reconnect automatically to your active TV, PC, or Bluetooth target when you unlock your phone",
                icon = { tint -> GlassIconWifi(tint) },
                trailing = {
                    Switch(
                        checked = autoReconnectOnUnlock,
                        onCheckedChange = { vm.setAutoReconnectOnUnlock(it) }
                    )
                },
                onClick = { vm.setAutoReconnectOnUnlock(!autoReconnectOnUnlock) }
            )
        }

        // ----- WI-FI INPUT & P2P quick access when viewing other modes -----
        if (vm.connectionMode != ConnectionMode.WIFI_INPUT) {
            GlassSettingsGroup("WI-FI INPUT & P2P") {
                GlassSettingsRow(
                    title = "Wi-Fi & Wi-Fi Direct Input",
                    subtitle = when {
                        vm.wifiInputHost.isNotBlank() -> "${vm.wifiInputTransport.label} · ${vm.wifiInputHost}"
                        remoteEndpoint.isNotBlank() -> "Cross-network · $remoteEndpoint"
                        else -> "Control PCs (Windows/macOS/Linux) or another phone"
                    },
                    value = vm.wifiInputTarget.label,
                    icon = { tint -> GlassIconWifi(tint) },
                    onClick = { showWifiInputExpanded = !showWifiInputExpanded }
                )
                AnimatedVisibility(visible = showWifiInputExpanded) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        WifiInputEditorContent(vm, onScanPcQr = { showQrScanner = true })
                    }
                }
            }
        }

        // ----- APPEARANCE & ROTATION -----
        val activePalette = LocalTvPalette.current
        GlassSettingsGroup("APPEARANCE & ROTATION") {
            GlassSettingsRow(
                title = "Active Theme: ${if (activePalette.isDark) "Dark" else "Light"}",
                subtitle = if (activePalette.isDark) {
                    "Material 3 Midnight Slate palette (#0F172A · #22D3EE · #818CF8)"
                } else {
                    "Material 3 Crisp Cool Light palette (#F8FAFC · #0E7490 · #4F46E5)"
                },
                icon = { GlassIconPalette(tint = Accent) }
            )

            GlassSettingsDivider()

            GlassSettingsRow(
                title = "Force rotate app 180°",
                subtitle = "Flip Deckora upside down immediately" + if (vm.forceRotate180) " (ON)" else " (OFF)",
                icon = { tint -> GlassIconRotate(tint) },
                trailing = {
                    Switch(
                        checked = vm.forceRotate180,
                        onCheckedChange = { vm.toggleForceRotate180() }
                    )
                },
                onClick = { vm.toggleForceRotate180() }
            )

            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                Key3D(
                    if (vm.forceRotate180) "ROTATE BACK TO NORMAL" else "FORCE ROTATE 180°",
                    Modifier.fillMaxWidth(),
                    base = if (vm.forceRotate180) Accent else KeyBase,
                    faceHeight = 44.dp,
                    fontSize = 13.sp
                ) { vm.toggleForceRotate180() }
            }

            GlassSettingsDivider()

            GlassSettingsRow(
                title = "Auto-rotate 180° for IR dongle",
                subtitle = "Flip automatically when USB OTG or audio-jack IR dongle is plugged in",
                icon = { tint -> GlassIconRotate(tint) },
                trailing = {
                    Switch(
                        checked = vm.autoRotateOnIrDongle,
                        onCheckedChange = { vm.setAutoRotateOnIrDongle(it) }
                    )
                },
                onClick = { vm.setAutoRotateOnIrDongle(!vm.autoRotateOnIrDongle) }
            )

            GlassSettingsDivider()

            GlassSettingsRow(
                title = "Force-rotate apps 180°",
                subtitle = "Per-app upside-down launcher & accessibility watcher",
                value = "${vm.forceRotatePackages.size} selected",
                icon = { tint -> GlassIconRotate(tint) },
                onClick = {
                    canWrite = ForceRotateAccessibilityService.canWriteSettings(context)
                    serviceOn = ForceRotateAccessibilityService.isEnabled(context)
                    showRotationAppsExpanded = !showRotationAppsExpanded
                }
            )

            AnimatedVisibility(visible = showRotationAppsExpanded) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Chosen apps open upside down automatically. Normal rotation is restored when you leave them.",
                        color = TextDim,
                        fontSize = 12.sp
                    )
                    Text(
                        "Modify system settings: " + if (canWrite) "Granted" else "Not granted",
                        color = if (canWrite) Good else Warn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!canWrite) {
                        Key3D("Allow modifying system settings", Modifier.fillMaxWidth(), faceHeight = 42.dp, fontSize = 13.sp) {
                            context.startActivity(
                                Intent(AndroidSettings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    Text(
                        "Watcher service (Accessibility): " + if (serviceOn) "On" else "Off",
                        color = if (serviceOn) Good else Warn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!serviceOn) {
                        Key3D("Open Accessibility settings", Modifier.fillMaxWidth(), faceHeight = 42.dp, fontSize = 13.sp) {
                            context.startActivity(
                                Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        Text("Then turn on “Deckora force-rotate”.", color = TextDim, fontSize = 12.sp)
                    }
                    Key3D("Choose apps to force-rotate", Modifier.fillMaxWidth(), base = Accent, faceHeight = 44.dp, fontSize = 13.sp) {
                        canWrite = ForceRotateAccessibilityService.canWriteSettings(context)
                        serviceOn = ForceRotateAccessibilityService.isEnabled(context)
                        showPicker = true
                    }
                }
            }
        }

        // ----- IR BLASTER quick summary when not in IR mode -----
        if (vm.connectionMode != ConnectionMode.IR) {
            GlassSettingsGroup("IR BLASTER") {
                GlassSettingsRow(
                    title = "IR Blaster & Custom Remotes",
                    subtitle = if (vm.hasIrHardware) {
                        "${vm.irCategory.label} · ${vm.irProfile.brand}"
                    } else {
                        "No built-in or USB IR emitter detected"
                    },
                    value = if (vm.hasIrHardware) "Ready" else "Setup",
                    onClick = { vm.openIrSetup() }
                )
            }
        }

        // ----- UPDATES -----
        GlassSettingsGroup("UPDATES") {
            GlassSettingsRow(
                title = "Installed version",
                subtitle = vm.updateText.ifEmpty { "Check GitHub releases for a newer APK" },
                value = "v${vm.currentVersion()}"
            )
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AnimatedVisibility(visible = vm.busy) {
                    UpdateProgressIndicator(vm.updateText)
                }
                Key3D(
                    if (vm.busy) "Please wait..." else "Check for updates",
                    Modifier.fillMaxWidth(),
                    faceHeight = 48.dp,
                    fontSize = 13.sp
                ) {
                    if (!vm.busy) vm.checkUpdate()
                }
                vm.updateInfo?.let { info ->
                    Key3D("Install version ${info.version}", Modifier.fillMaxWidth(), base = Accent, faceHeight = 48.dp, fontSize = 13.sp) {
                        if (!vm.busy) vm.installUpdate()
                    }
                    if (info.notes.isNotBlank()) {
                        Text(info.notes.take(400), color = TextDim, fontSize = 12.sp)
                    }
                }
            }
        }

        // ----- INVITE & SHARE -----
        val invitePlan = InviteSharePlanner.plan(vm.isOnlineForInvite, vm.currentVersion())
        SettingsInviteShareContent(
            isOnline = vm.isOnlineForInvite,
            appVersion = vm.currentVersion(),
            preparingOfflineApk = vm.preparingOfflineApk,
            statusNote = vm.inviteShareStatus,
            onInviteOrShare = {
                val latestPlan = vm.currentInviteSharePlan()
                if (latestPlan.mode == InviteShareMode.ONLINE_GITHUB_RELEASES) {
                    try {
                        context.startActivity(vm.buildOnlineInviteShareIntent())
                    } catch (_: Exception) {
                    }
                } else {
                    vm.prepareOfflineApkShare { shareIntent ->
                        if (shareIntent != null) {
                            try {
                                context.startActivity(shareIntent)
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            },
            onOpenReleases = {
                try {
                    context.startActivity(vm.buildOpenReleasesIntent())
                } catch (_: Exception) {
                }
            },
            onLocalWifiApkShare = {
                PcToolsState.refreshLocalIp(context)
                if (!PcToolsState.webHubRunning) {
                    PcWebcamService.startWebHub(context)
                }
                val apkUrl = "${PcToolsState.webcamUrl()}/download/deckora.apk"
                try {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Deckora Local APK", apkUrl))
                    Toast.makeText(context, "Copied $apkUrl", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                }
            }
        )

        // ----- ABOUT -----
        GlassSettingsGroup("ABOUT") {
            GlassSettingsRow(
                title = "Deckora",
                subtitle = "Control Samsung Tizen & Android/Google TVs, PCs/Phones over Wi-Fi & Wi-Fi Direct, Bluetooth HID, Phone Audio Bridge & IR Blaster.",
                value = "v${vm.currentVersion()}",
                icon = { tint -> GlassIconInfo(tint) }
            )
            GlassSettingsDivider()
            GlassSettingsRow(
                title = "Developer",
                value = "Harold Trinidad"
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
fun UpdateProgressIndicator(updateText: String) {
    val transition = rememberInfiniteTransition(label = "updateProgress")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "updateSweep"
    )
    val ringAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "updateRing"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.6f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "updatePulse"
    )
    val bounce by transition.animateFloat(
        initialValue = -2.5f,
        targetValue = 2.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 550, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "updateBounce"
    )
    val trackColor = KeyBase
    val fillColor = Accent.copy(alpha = pulse)
    val dimColor = TextDim
    val activeStep = when {
        updateText.contains("installer", ignoreCase = true) ||
            updateText.contains("allow installs", ignoreCase = true) -> 2
        updateText.startsWith("Downloading", ignoreCase = true) -> 1
        else -> 0
    }
    val phaseText = when (activeStep) {
        2 -> "Preparing package installer..."
        1 -> "Downloading update APK..."
        else -> "Checking GitHub releases..."
    }

        val palette = LocalTvPalette.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.panelElevated, RoundedCornerShape(14.dp))
                .border(1.dp, palette.borderSubtle, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Canvas(modifier = Modifier.size(30.dp)) {
                val strokeWidth = 3.dp.toPx()
                drawCircle(color = trackColor, style = Stroke(width = strokeWidth))
                drawArc(
                    color = fillColor,
                    startAngle = ringAngle - 90f,
                    sweepAngle = 110f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                val cx = size.width / 2f
                val cy = size.height / 2f + bounce * 1.5f
                val shaftTop = cy - size.height * 0.16f
                val shaftBottom = cy + size.height * 0.14f
                drawLine(
                    color = fillColor,
                    start = Offset(cx, shaftTop),
                    end = Offset(cx, shaftBottom),
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                val arrow = Path().apply {
                    moveTo(cx - size.width * 0.14f, cy + size.height * 0.03f)
                    lineTo(cx, shaftBottom + size.height * 0.04f)
                    lineTo(cx + size.width * 0.14f, cy + size.height * 0.03f)
                }
                drawPath(
                    path = arrow,
                    color = fillColor,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(phaseText, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (updateText.isNotBlank()) {
                    Text(updateText, color = dimColor, fontSize = 11.sp)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Check", "Download", "Install").forEachIndexed { idx, label ->
                val active = idx == activeStep
                val done = idx < activeStep
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            when {
                                active -> palette.primaryContainer
                                done -> palette.panel
                                else -> palette.keyBase
                            },
                            RoundedCornerShape(8.dp)
                        )
                        .border(
                            1.dp,
                            when {
                                active -> palette.accent
                                done -> palette.good
                                else -> palette.borderSubtle
                            },
                            RoundedCornerShape(8.dp)
                        )
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = when {
                            active -> palette.onPrimaryContainer
                            done -> palette.good
                            else -> palette.textDim
                        },
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50))
        ) {
            drawRoundRect(
                color = trackColor,
                size = size,
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
            )
            val barWidth = size.width * 0.36f
            val travelWidth = size.width + barWidth
            val startX = (sweep * travelWidth) - barWidth
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(startX, 0f),
                size = Size(barWidth, size.height),
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
            )
        }
    }
}

private data class PickableApp(val label: String, val pkg: String)

@Composable
private fun ForceRotateAppPickerDialog(vm: RemoteViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val rotate180 = LocalRotateUi180.current
    var search by remember { mutableStateOf("") }
    val apps = remember {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherApps = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .map { info ->
                PickableApp(
                    label = info.loadLabel(pm).toString(),
                    pkg = info.activityInfo.packageName
                )
            }
        val allApps = pm.getInstalledApplications(PackageManager.MATCH_ALL)
            .map { appInfo ->
                PickableApp(
                    label = appInfo.loadLabel(pm).toString(),
                    pkg = appInfo.packageName
                )
            }
        (launcherApps + allApps)
            .distinctBy { it.pkg }
            .filter { it.pkg != context.packageName }
            .sortedBy { it.label.lowercase() }
    }
    val filtered = if (search.isBlank()) apps else apps.filter {
        it.label.contains(search, ignoreCase = true) || it.pkg.contains(search, ignoreCase = true)
    }
    val selected = vm.forceRotatePackages
    val appliedApps = filtered.filter { it.pkg in selected }
    val notAppliedApps = filtered.filter { it.pkg !in selected }
    var tab by remember { mutableStateOf(0) }

    @Composable
    fun appRow(app: PickableApp) {
        val isOn = app.pkg in selected
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { vm.toggleForceRotatePackage(app.pkg) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = isOn,
                onCheckedChange = { vm.toggleForceRotatePackage(app.pkg) }
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(app.label, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(app.pkg, color = TextDim, fontSize = 11.sp)
            }
            Text(
                if (isOn) "APPLIED" else "—",
                color = if (isOn) AccentText else TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
            .border(1.dp, BorderSubtle, RoundedCornerShape(24.dp)),
        containerColor = PanelElevated,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Force-rotate 180°", color = TextMain, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Search apps") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Key3D("All (${filtered.size})", Modifier.weight(1f),
                        base = if (tab == 0) Accent else KeyBase, faceHeight = 38.dp, fontSize = 11.sp) { tab = 0 }
                    Key3D("Applied (${appliedApps.size})", Modifier.weight(1f),
                        base = if (tab == 1) Accent else KeyBase, faceHeight = 38.dp, fontSize = 11.sp) { tab = 1 }
                    Key3D("Other (${notAppliedApps.size})", Modifier.weight(1f),
                        base = if (tab == 2) Accent else KeyBase, faceHeight = 38.dp, fontSize = 11.sp) { tab = 2 }
                }
                Text(
                    "${selected.size} selected for force-rotate",
                    color = TextDim,
                    fontSize = 12.sp
                )
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    when (tab) {
                        1 -> {
                            item(key = "__applied_header") {
                                Text("APPLIED — these open upside down",
                                    color = AccentText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            if (appliedApps.isEmpty()) {
                                item(key = "__applied_empty") {
                                    Text("No apps applied yet. Switch to All and tick an app.",
                                        color = TextDim, fontSize = 12.sp)
                                }
                            }
                            items(appliedApps, key = { it.pkg }) { app -> appRow(app) }
                        }
                        2 -> {
                            item(key = "__not_header") {
                                Text("NOT APPLIED — normal rotation",
                                    color = TextDim, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            if (notAppliedApps.isEmpty()) {
                                item(key = "__not_empty") {
                                    Text("Everything shown is applied.",
                                        color = TextDim, fontSize = 12.sp)
                                }
                            }
                            items(notAppliedApps, key = { it.pkg }) { app -> appRow(app) }
                        }
                        else -> {
                            if (appliedApps.isNotEmpty()) {
                                item(key = "__all_applied_header") {
                                    Text("APPLIED (${appliedApps.size})",
                                        color = AccentText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                items(appliedApps, key = { it.pkg }) { app -> appRow(app) }
                            }
                            if (notAppliedApps.isNotEmpty()) {
                                item(key = "__all_not_header") {
                                    Text("NOT APPLIED (${notAppliedApps.size})",
                                        color = TextDim, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                items(notAppliedApps, key = { "x_" + it.pkg }) { app -> appRow(app) }
                            }
                            if (filtered.isEmpty()) {
                                item(key = "__all_empty") {
                                    Text("No apps match your search.",
                                        color = TextDim, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = AccentText, fontWeight = FontWeight.SemiBold) }
        }
    )
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card3D(
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun IrSections(vm: RemoteViewModel) {
    var showBuilder by remember { mutableStateOf(false) }
    var editingCustomRemote by remember { mutableStateOf<CustomIrRemote?>(null) }

    if (showBuilder) {
        IrReplicateDialog(
            vm = vm,
            onDismiss = {
                showBuilder = false
                editingCustomRemote = null
            },
            initialRemote = editingCustomRemote
        )
    }

    SectionCard("IR blaster") {
        val bannerShape = RoundedCornerShape(14.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelElevated, bannerShape)
                .border(1.dp, BorderSubtle, bannerShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(if (vm.hasIrHardware) Good else Danger, CircleShape)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = when {
                    vm.hasBuiltInIr -> "Built-in IR emitter ready"
                    vm.usbIrDiagnostics.attached && vm.usbIrDiagnostics.hasPermission -> "USB OTG IR blaster ready"
                    vm.usbIrDiagnostics.attached -> "USB OTG IR dongle detected (tap Connect USB IR)"
                    else -> "No built-in or USB IR blaster detected"
                },
                color = when {
                    vm.hasBuiltInIr || (vm.usbIrDiagnostics.attached && vm.usbIrDiagnostics.hasPermission) -> Good
                    vm.usbIrDiagnostics.attached -> Warn
                    else -> DangerText
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        val dongle = vm.irDongleState
        val usbDiag = vm.usbIrDiagnostics
        val dongleKindLabel = when (dongle.kind) {
            IrDongleKind.USB_OTG -> "USB OTG"
            IrDongleKind.AUDIO_JACK -> "Audio jack"
            IrDongleKind.NONE -> ""
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelElevated, bannerShape)
                .border(1.dp, BorderSubtle, bannerShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(if (dongle.attached) Accent else TextDim, CircleShape)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (dongle.attached) {
                        val idSuffix = if (usbDiag.attached && usbDiag.vendorIdHex.isNotEmpty()) {
                            " (${usbDiag.vendorIdHex}:${usbDiag.productIdHex})"
                        } else ""
                        "$dongleKindLabel IR dongle: ${dongle.deviceName}$idSuffix"
                    } else {
                        "No external IR dongle detected"
                    },
                    color = if (dongle.attached) TextMain else TextDim,
                    fontSize = 13.sp,
                    fontWeight = if (dongle.attached) FontWeight.SemiBold else FontWeight.Normal
                )
            }
            if (usbDiag.attached) {
                Text(
                    text = usbDiag.statusText,
                    color = if (usbDiag.hasPermission) TextDim else Warn,
                    fontSize = 12.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Key3D(
                        label = if (vm.usbIrBusy) "Checking..." else if (usbDiag.hasPermission) "Test USB handshake" else "Connect USB IR",
                        modifier = Modifier.weight(1f),
                        base = Accent,
                        faceHeight = 42.dp,
                        fontSize = 13.sp
                    ) { vm.connectUsbIrDongle() }
                    Key3D(
                        label = "Test IR power",
                        modifier = Modifier.weight(1f),
                        faceHeight = 42.dp,
                        fontSize = 13.sp
                    ) { vm.testUsbIrPower() }
                }
            }
        }

        Card3D(
            cornerRadius = 18.dp,
            elevated = true,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Badge3D(text = vm.irCategory.label, tone = Accent)
                    Text(
                        text = vm.irProfile.brand,
                        color = TextMain,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = vm.irProfile.description,
                        color = TextDim,
                        fontSize = 12.sp
                    )
                }
                val totalProfiles = IrDatabase.profilesFor(vm.irCategory).size
                val currentIndex = IrDatabase.profilesFor(vm.irCategory)
                    .indexOfFirst { it.id == vm.irProfile.id }
                    .coerceAtLeast(0)
                Badge3D(text = "${currentIndex + 1} / $totalProfiles", tone = Accent)
            }
            Key3D(
                label = "Setup IR remote",
                modifier = Modifier.fillMaxWidth(),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 15.sp
            ) { vm.openIrSetup() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key3D(
                    label = "Previous",
                    modifier = Modifier.weight(1f),
                    faceHeight = 40.dp,
                    fontSize = 13.sp
                ) { vm.stepIrTemplate(-1) }
                Key3D(
                    label = "Next",
                    modifier = Modifier.weight(1f),
                    faceHeight = 40.dp,
                    fontSize = 13.sp
                ) { vm.stepIrTemplate(1) }
                val primaryAction = if (vm.irCategory == ApplianceCategory.FAN) IrAction.FAN_POWER else IrAction.POWER
                Key3D(
                    label = "Test",
                    modifier = Modifier.weight(0.9f),
                    base = Danger,
                    faceHeight = 40.dp,
                    fontSize = 13.sp
                ) { vm.testIrMatcherAction(primaryAction) }
            }
        }
    }

    SectionCard("Custom & Replicated IR") {
        Text(
            "Build custom IR remotes, capture signals from compatible USB learning dongles, or import/export JSON definitions.",
            color = TextDim,
            fontSize = 13.sp
        )
        Key3D("Open IR Builder / Replicator", Modifier.fillMaxWidth(), base = Accent) {
            editingCustomRemote = null
            showBuilder = true
        }
        if (vm.customIrRemotes.isEmpty()) {
            Text("No custom IR remotes saved yet.", color = TextDim, fontSize = 13.sp)
        } else {
            vm.customIrRemotes.toList().forEach { remote ->
                val selected = vm.selectedCustomIrRemoteId == remote.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PanelElevated, RoundedCornerShape(14.dp))
                        .border(1.dp, if (selected) Accent else BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(remote.name, color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            "${remote.applianceType} · ${remote.buttons.size} buttons · ${remote.columns} cols",
                            color = TextDim,
                            fontSize = 12.sp
                        )
                    }
                    Key3D(
                        label = if (selected) "Active" else "Use",
                        modifier = Modifier.width(68.dp),
                        base = if (selected) Accent else KeyBase,
                        faceHeight = 48.dp,
                        fontSize = 12.sp
                    ) {
                        vm.selectCustomIrRemote(if (selected) null else remote.id)
                        if (!selected && vm.connectionMode != ConnectionMode.IR) {
                            vm.selectMode(ConnectionMode.IR)
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Key3D(
                        label = "Edit",
                        modifier = Modifier.width(62.dp),
                        faceHeight = 48.dp,
                        fontSize = 12.sp
                    ) {
                        editingCustomRemote = remote
                        showBuilder = true
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Key3D(
                        label = "Del",
                        modifier = Modifier.width(56.dp),
                        base = Danger,
                        faceHeight = 48.dp,
                        fontSize = 12.sp
                    ) {
                        vm.deleteCustomIrRemote(remote.id)
                    }
                }
            }
        }
    }
}

@Composable
private fun WifiSections(vm: RemoteViewModel) {
    var name by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    SectionCard("TV connection") {
        Text("TV brand", color = TextMain, fontWeight = FontWeight.SemiBold)
        BrandRegistry.allBrands().chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { b ->
                    Key3D(
                        b.label,
                        Modifier.weight(1f),
                        base = if (vm.brand == b) Accent else KeyBase,
                        faceHeight = 46.dp,
                        fontSize = 13.sp
                    ) { vm.selectBrand(b) }
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }

        if (!vm.brand.supportsWifi) {
            Text(vm.brand.pairingHint, color = Warn, fontSize = 13.sp)
            Key3D("Switch to IR Blaster", Modifier.fillMaxWidth(), base = Accent) {
                vm.switchToIrForBrand(vm.brand)
            }
        } else {
            OutlinedTextField(
                value = vm.ip,
                onValueChange = { vm.updateIp(it) },
                label = { Text("TV IP address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            Key3D(
                if (vm.scanning) "Scanning..." else "Scan network for TVs",
                Modifier.fillMaxWidth(),
                faceHeight = 48.dp
            ) { if (!vm.scanning) vm.scan() }
            DeckoraAnimatedProgressBanner(
                title = "Scanning network for ${vm.brand.label} TVs",
                detail = vm.scanMessage.ifBlank { "Searching local subnet via mDNS & SSDP..." },
                active = vm.scanning
            )
            if (vm.scanMessage.isNotEmpty()) {
                Text(vm.scanMessage, color = TextDim, fontSize = 13.sp)
            }
            vm.found.toList().forEach { tv ->
                Key3D("${tv.name}  ${tv.host}", Modifier.fillMaxWidth(), faceHeight = 44.dp, fontSize = 14.sp) {
                    vm.updateIp(tv.host)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Key3D("Connect", Modifier.weight(1f), base = Accent) { vm.connect() }
                Key3D("Disconnect", Modifier.weight(1f)) { vm.disconnect() }
            }
            Text(vm.status, color = TextDim, fontSize = 13.sp)
            Text(vm.brand.pairingHint, color = TextDim, fontSize = 13.sp)
        }
    }

    if (vm.brand.supportsWifi) {
        SectionCard("My apps") {
            if (vm.apps.isEmpty()) {
                Text("No apps registered yet.", color = TextDim, fontSize = 13.sp)
            }
            vm.apps.toList().forEach { app ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.name, color = TextMain, fontWeight = FontWeight.SemiBold)
                        Text(app.id, color = TextDim, fontSize = 12.sp)
                    }
                    Key3D(
                        "Remove",
                        Modifier.width(100.dp),
                        base = Danger,
                        faceHeight = 38.dp,
                        fontSize = 13.sp
                    ) { vm.removeApp(app) }
                }
            }
            Text("Register an app", color = TextMain, fontWeight = FontWeight.SemiBold)
            if (vm.brand.protocol == BrandProtocol.ANDROID_TV_V2) {
                Text(
                    "Google TV does not share its app list. Type the package name (com.netflix.ninja) or an app link. Names are not checked against the TV.",
                    color = TextDim,
                    fontSize = 13.sp
                )
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name on the button") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = id,
                onValueChange = { id = it },
                label = { Text(vm.brand.appFieldLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Key3D("Add app", Modifier.fillMaxWidth(), base = Accent) {
                vm.addApp(name, id)
                name = ""
                id = ""
            }
        }

        if (vm.brand.protocol == BrandProtocol.SAMSUNG_TIZEN) SectionCard("Apps installed on the TV") {
            Text(
                "Connect first, then tap Find apps. Tap Add next to an app to put it on the Remote tab. This is the easiest way to get the TizenTube ID.",
                color = TextDim,
                fontSize = 13.sp
            )
            Key3D("Find apps", Modifier.fillMaxWidth()) { vm.listAppsOnTv() }
            if (vm.tvAppsMessage.isNotEmpty()) {
                Text(vm.tvAppsMessage, color = TextDim, fontSize = 13.sp)
            }
            vm.tvApps.forEach { app ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.name, color = TextMain, fontWeight = FontWeight.SemiBold)
                        Text(app.id, color = TextDim, fontSize = 12.sp)
                    }
                    Key3D(
                        "Add",
                        Modifier.width(80.dp),
                        base = Accent,
                        faceHeight = 38.dp,
                        fontSize = 13.sp
                    ) { vm.addApp(app.name, app.id) }
                }
            }
        }
    }
}

@Composable
private fun WifiInputSection(vm: RemoteViewModel, onScanPcQr: () -> Unit = {}) {
    SectionCard("Wi-Fi & Wi-Fi Direct Input") {
        WifiInputEditorContent(vm, onScanPcQr = onScanPcQr)
    }
}

@Composable
private fun WifiInputEditorContent(vm: RemoteViewModel, onScanPcQr: () -> Unit = {}) {
    val remoteEndpoint by vm.wifiInputRemoteEndpoint.collectAsState()
    val p2pPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.startWifiDirectDiscovery()
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Control a Windows/macOS/Linux PC (run tools/pc_input_receiver.py) or another Android phone running Deckora over Wi-Fi, Wi-Fi Direct, or remote tunnel.",
            color = TextDim,
            fontSize = 12.sp
        )
        Key3D(
            label = "Scan PC Pairing QR",
            modifier = Modifier.fillMaxWidth(),
            base = Accent,
            faceHeight = 42.dp,
            fontSize = 13.sp
        ) { onScanPcQr() }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WifiInputTransport.values().forEach { t ->
                Key3D(
                    label = t.label,
                    modifier = Modifier.weight(1f),
                    base = if (vm.wifiInputTransport == t) Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) { vm.selectWifiInputTransport(t) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WifiInputTarget.values().forEach { tgt ->
                Key3D(
                    label = tgt.label,
                    modifier = Modifier.weight(1f),
                    base = if (vm.wifiInputTarget == tgt) Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) { vm.selectWifiInputTarget(tgt) }
            }
        }
        OutlinedTextField(
            value = vm.wifiInputHost,
            onValueChange = { vm.updateWifiInputHost(it) },
            label = { Text("Target IP address (optional if Remote Endpoint set)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = remoteEndpoint,
            onValueChange = { vm.setWifiInputRemoteEndpoint(it) },
            label = { Text("Remote Endpoint (wss:// / ws:// / tcp://)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = vm.wifiInputPin,
            onValueChange = { vm.updateWifiInputPin(it) },
            label = { Text("Pairing PIN / Token (optional)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            modifier = Modifier.fillMaxWidth()
        )
        DeckoraAnimatedProgressBanner(
            title = "Scanning for Wi-Fi / P2P targets",
            detail = "Searching local network and Wi-Fi Direct peers...",
            active = vm.scanningWifiInputPeers ||
                vm.wifiDirectState.phase == WifiDirectPhase.DISCOVERING ||
                vm.wifiDirectState.phase == WifiDirectPhase.CONNECTING
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D(
                label = if (vm.scanningWifiInputPeers) "Scanning..." else "Scan Wi-Fi Input",
                modifier = Modifier.weight(1f),
                faceHeight = 48.dp,
                fontSize = 12.sp
            ) { vm.scanWifiInputPeers() }
            Key3D(
                label = "Scan Wi-Fi Direct",
                modifier = Modifier.weight(1f),
                faceHeight = 48.dp,
                fontSize = 12.sp
            ) {
                val missing = vm.wifiDirectMissingPermissions()
                if (missing.isNotEmpty()) {
                    p2pPermLauncher.launch(missing.toTypedArray())
                } else {
                    vm.startWifiDirectDiscovery()
                }
            }
        }
        if (vm.wifiDirectState.statusText.isNotBlank() && vm.wifiDirectState.phase != WifiDirectPhase.IDLE) {
            Text(
                text = "Wi-Fi Direct: ${vm.wifiDirectState.statusText}",
                color = if (vm.wifiDirectState.phase == WifiDirectPhase.CONNECTED) Good else TextDim,
                fontSize = 12.sp
            )
        }
        vm.wifiInputDiscoveredPeers.forEach { peer ->
            Key3D(
                label = "${peer.name} (${peer.ip})",
                modifier = Modifier.fillMaxWidth(),
                faceHeight = 38.dp,
                fontSize = 12.sp
            ) {
                vm.updateWifiInputHost(peer.ip)
                vm.updateWifiInputPort(peer.inputPort)
                vm.selectWifiInputTarget(if (peer.role.equals("pc", ignoreCase = true)) WifiInputTarget.PC else WifiInputTarget.ANDROID)
                vm.selectMode(ConnectionMode.WIFI_INPUT)
                vm.connect()
            }
        }
        vm.wifiDirectState.peers.forEach { p2p ->
            Key3D(
                label = "P2P: ${p2p.deviceName}",
                modifier = Modifier.fillMaxWidth(),
                faceHeight = 38.dp,
                fontSize = 12.sp
            ) {
                vm.selectMode(ConnectionMode.WIFI_INPUT)
                vm.selectWifiInputTransport(WifiInputTransport.WIFI_DIRECT)
                vm.connectWifiDirectPeer(p2p, isReceiverRole = false)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Connect", Modifier.weight(1f), base = Accent) {
                vm.selectMode(ConnectionMode.WIFI_INPUT)
                vm.connect()
            }
            Key3D("Disconnect", Modifier.weight(1f)) { vm.disconnect() }
        }
        Text(vm.status, color = TextDim, fontSize = 12.sp)
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun SettingsDeviceListsSection(vm: RemoteViewModel) {
    val ctx = LocalContext.current
    val btDiscovery = remember(ctx) { BluetoothDiscoveryController(ctx) }
    val btScanState by btDiscovery.state.collectAsState()

    var pairedExpanded by rememberSaveable { mutableStateOf(false) }
    var availableExpanded by rememberSaveable { mutableStateOf(false) }
    var autoEnableBtOnScan by rememberSaveable { mutableStateOf(true) }
    var scanNotice by remember { mutableStateOf("") }

    DisposableEffect(btDiscovery) {
        btDiscovery.onDeviceBonded = { bondedAddress ->
            btDiscovery.prepareForConnect()
            vm.selectMode(ConnectionMode.BLUETOOTH)
            vm.selectBluetoothDevice(bondedAddress)
            vm.connect()
        }
        btDiscovery.refresh()
        onDispose {
            btDiscovery.onDeviceBonded = null
            btDiscovery.dispose()
        }
    }

    fun startWifiScans() {
        vm.scan()
        vm.scanWifiInputPeers()
    }

    val btEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            scanNotice = ""
            btDiscovery.startDiscoveryAfterEnable()
        } else {
            scanNotice = "Bluetooth remained off — Wi-Fi scan ran without Bluetooth."
        }
        startWifiScans()
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        when (btDiscovery.planScan()) {
            BtScanStep.READY_TO_SCAN -> {
                scanNotice = ""
                btDiscovery.startDiscoveryAfterEnable()
                startWifiScans()
            }
            BtScanStep.REQUEST_ENABLE_BT -> {
                if (autoEnableBtOnScan) {
                    btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } else {
                    scanNotice = "Bluetooth is off (auto-enable disabled) — scanning Wi-Fi only."
                    startWifiScans()
                }
            }
            BtScanStep.REQUEST_PERMISSIONS -> {
                scanNotice = "Bluetooth scan permission denied — scanning Wi-Fi only."
                startWifiScans()
            }
            BtScanStep.UNSUPPORTED_NO_ADAPTER -> {
                scanNotice = "No Bluetooth adapter — scanning Wi-Fi only."
                startWifiScans()
            }
        }
    }

    fun runCombinedScan() {
        availableExpanded = true
        btDiscovery.refresh()
        when (btDiscovery.planScan()) {
            BtScanStep.READY_TO_SCAN -> {
                scanNotice = ""
                btDiscovery.startDiscoveryAfterEnable()
                startWifiScans()
            }
            BtScanStep.REQUEST_PERMISSIONS -> {
                val missing = BluetoothSupport.missingScanPermissions(ctx)
                if (missing.isNotEmpty()) {
                    btPermLauncher.launch(missing.toTypedArray())
                } else {
                    startWifiScans()
                }
            }
            BtScanStep.REQUEST_ENABLE_BT -> {
                if (autoEnableBtOnScan) {
                    btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } else {
                    scanNotice = "Bluetooth is off (auto-enable disabled) — scanning Wi-Fi only."
                    startWifiScans()
                }
            }
            BtScanStep.UNSUPPORTED_NO_ADAPTER -> {
                scanNotice = "No Bluetooth adapter — scanning Wi-Fi only."
                startWifiScans()
            }
        }
    }

    val activeHost = if (vm.connectionMode == ConnectionMode.WIFI_INPUT) vm.wifiInputHost else vm.ip
    val partitioned = remember(
        vm.found.toList(),
        vm.wifiInputDiscoveredPeers,
        vm.wifiDirectState.peers,
        btScanState.pairedDevices,
        btScanState.availableDevices,
        vm.savedDevices.toList(),
        activeHost,
        vm.btAddress
    ) {
        RadarScannerLogic.partitionDevices(
            wifiTvs = vm.found.toList(),
            inputPeers = vm.wifiInputDiscoveredPeers,
            p2pPeers = vm.wifiDirectState.peers,
            pairedBtDevices = btScanState.pairedDevices,
            availableBtDevices = btScanState.availableDevices,
            savedDevices = vm.savedDevices.toList(),
            activeHost = activeHost,
            activeBtAddress = vm.btAddress
        )
    }

    GlassSettingsGroup("DEVICE LISTS & SCANNING") {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Auto-enable Bluetooth when scanning",
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = autoEnableBtOnScan,
                    onCheckedChange = { autoEnableBtOnScan = it }
                )
            }

            val anyScanning = btScanState.scanning || vm.scanning || vm.scanningWifiInputPeers
            DeckoraAnimatedProgressBanner(
                title = "Scanning for nearby devices",
                detail = "Discovering TVs, PCs, and Bluetooth devices...",
                active = anyScanning
            )
            Key3D(
                label = if (anyScanning) {
                    "Scanning Devices..."
                } else {
                    "Scan Paired & Available Devices"
                },
                modifier = Modifier.fillMaxWidth(),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 13.sp
            ) {
                runCombinedScan()
            }

            if (scanNotice.isNotBlank()) {
                Text(scanNotice, color = Warn, fontSize = 12.sp)
            }

            // Collapsible Paired Devices
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { pairedExpanded = !pairedExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Paired Devices (${partitioned.paired.size})",
                    color = TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (pairedExpanded) "Hide ▲" else "Show ▼",
                    color = AccentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            AnimatedVisibility(visible = pairedExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (partitioned.paired.isEmpty()) {
                        Text("No paired or saved devices yet.", color = TextDim, fontSize = 12.sp)
                    } else {
                        partitioned.paired.forEach { node ->
                            Key3D(
                                label = "${node.kind.badge}: ${node.label}",
                                modifier = Modifier.fillMaxWidth(),
                                base = if (node.isActive) Accent else KeyBase,
                                faceHeight = 38.dp,
                                fontSize = 12.sp
                            ) {
                                val saved = if (node.id.startsWith("saved:")) {
                                    vm.savedDevices.firstOrNull { it.id == node.id.removePrefix("saved:") }
                                } else null
                                if (saved != null) {
                                    if (saved.type == SavedDeviceType.BLUETOOTH_HID) btDiscovery.prepareForConnect()
                                    vm.selectAndConnectSavedDevice(saved)
                                } else if (node.kind == RadarDeviceKind.BLUETOOTH) {
                                    btDiscovery.prepareForConnect()
                                    vm.selectMode(ConnectionMode.BLUETOOTH)
                                    vm.selectBluetoothDevice(node.address)
                                    vm.connect()
                                }
                            }
                        }
                    }
                }
            }

            GlassSettingsDivider()

            // Collapsible Available Devices
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { availableExpanded = !availableExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Available Devices (${partitioned.available.size})",
                    color = TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (availableExpanded) "Hide ▲" else "Show ▼",
                    color = AccentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            AnimatedVisibility(visible = availableExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (partitioned.available.isEmpty()) {
                        Text("Tap Scan above to discover nearby TVs, PCs, and Bluetooth devices.", color = TextDim, fontSize = 12.sp)
                    } else {
                        partitioned.available.forEach { node ->
                            Key3D(
                                label = "${node.kind.badge}: ${node.label} (${node.subtitle})",
                                modifier = Modifier.fillMaxWidth(),
                                faceHeight = 38.dp,
                                fontSize = 12.sp
                            ) {
                                when (node.kind) {
                                    RadarDeviceKind.WIFI_TV -> {
                                        vm.selectMode(ConnectionMode.WIFI)
                                        vm.updateIp(node.address)
                                        vm.connect()
                                    }
                                    RadarDeviceKind.WIFI_INPUT_PC,
                                    RadarDeviceKind.WIFI_INPUT_PHONE -> {
                                        vm.selectMode(ConnectionMode.WIFI_INPUT)
                                        vm.selectWifiInputTarget(
                                            if (node.kind == RadarDeviceKind.WIFI_INPUT_PC) WifiInputTarget.PC else WifiInputTarget.ANDROID
                                        )
                                        vm.updateWifiInputHost(node.address)
                                        if (node.port > 0) vm.updateWifiInputPort(node.port)
                                        vm.connect()
                                    }
                                    RadarDeviceKind.WIFI_DIRECT -> {
                                        val peer = vm.wifiDirectState.peers.firstOrNull { it.deviceAddress == node.address }
                                        if (peer != null) {
                                            vm.selectMode(ConnectionMode.WIFI_INPUT)
                                            vm.selectWifiInputTransport(WifiInputTransport.WIFI_DIRECT)
                                            vm.connectWifiDirectPeer(peer, isReceiverRole = false)
                                        }
                                    }
                                    RadarDeviceKind.BLUETOOTH -> {
                                        btDiscovery.pairDevice(node.address)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsInviteShareContent(
    isOnline: Boolean,
    appVersion: String,
    preparingOfflineApk: Boolean,
    onInviteOrShare: () -> Unit,
    onLocalWifiApkShare: () -> Unit,
    onOpenReleases: () -> Unit = onInviteOrShare,
    statusNote: String = ""
) {
    val palette = LocalTvPalette.current
    val plan = InviteSharePlanner.plan(isOnline, appVersion)

    GlassSettingsGroup(
        header = "INVITE & SHARE",
        modifier = Modifier.testTag(DeckoraTestTags.SETTINGS_INVITE_SHARE)
    ) {
        GlassSettingsRow(
            title = "Invite & Share Deckora",
            subtitle = if (isOnline) {
                "Online · Share or open GitHub Releases"
            } else {
                "Offline · Share app APK locally via Bluetooth"
            },
            value = "v$appVersion",
            icon = { tint -> GlassIconCast(tint) },
            onClick = onInviteOrShare
        )

        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DeckoraAnimatedProgressBanner(
                title = "Preparing Deckora APK",
                detail = "Exporting v$appVersion for local Bluetooth / Wi-Fi transfer...",
                active = preparingOfflineApk
            )

            Text(
                text = if (isOnline) {
                    "Internet detected — share or open the official GitHub Releases page (${plan.releaseUrl})."
                } else {
                    "No internet detected — share the installed Deckora APK locally via Bluetooth or your phone's local Wi-Fi / Hotspot link."
                },
                color = palette.textDim,
                fontSize = 12.sp
            )

            if (isOnline) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Key3D(
                        label = "Share Download Link",
                        modifier = Modifier.weight(1f),
                        base = palette.accent,
                        faceHeight = 48.dp,
                        fontSize = 12.sp,
                        onClick = onInviteOrShare
                    )
                    Key3D(
                        label = "Open GitHub Releases",
                        modifier = Modifier.weight(1f),
                        base = palette.secondary,
                        faceHeight = 48.dp,
                        fontSize = 12.sp,
                        onClick = onOpenReleases
                    )
                }
            } else {
                Key3D(
                    label = if (preparingOfflineApk) "Preparing APK..." else "Share APK via Bluetooth",
                    modifier = Modifier.fillMaxWidth(),
                    base = palette.accent,
                    faceHeight = 48.dp,
                    fontSize = 13.sp,
                    enabled = !preparingOfflineApk,
                    onClick = onInviteOrShare
                )
            }

            Key3D(
                label = "Local Wi-Fi / Hotspot APK Link",
                modifier = Modifier.fillMaxWidth(),
                base = palette.keyBase,
                faceHeight = 48.dp,
                fontSize = 12.sp,
                onClick = onLocalWifiApkShare
            )

            if (statusNote.isNotBlank()) {
                Text(
                    text = statusNote,
                    color = palette.accentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
