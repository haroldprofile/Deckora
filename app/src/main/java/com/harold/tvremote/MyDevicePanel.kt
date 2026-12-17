package com.harold.tvremote

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MyDevicePanel(
    vm: RemoteViewModel,
    onScanPcQr: (() -> Unit)? = null
) {
    var customName by remember { mutableStateOf("") }
    var myDevicesExpanded by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Animated Radar Device Scanner (Wi-Fi TVs, Wi-Fi/P2P Input PCs & Phones, Bluetooth)
        RadarScannerView(vm = vm)

        if (onScanPcQr != null) {
            Key3D(
                label = "Scan PC Pairing QR",
                modifier = Modifier.fillMaxWidth(),
                base = Accent,
                faceHeight = 46.dp,
                fontSize = 14.sp
            ) {
                onScanPcQr()
            }
        }

        // Quick-control widget preview card (LIGHT / DARK / GLASSMORPHISM + Pin Widget)
        QuickControlCard(vm)

        SectionCardPublic("Save current device") {
            val currentSummary = when (vm.connectionMode) {
                ConnectionMode.WIFI -> if (vm.brand.supportsWifi && vm.ip.isNotBlank()) {
                    "Current: ${vm.brand.label} · ${vm.ip.trim()}"
                } else {
                    "Configure a Wi-Fi TV brand and IP address in Settings to save it."
                }
                ConnectionMode.WIFI_INPUT -> if (vm.wifiInputHost.isNotBlank()) {
                    "Current: ${vm.wifiInputTransport.label} · ${vm.wifiInputHost.trim()}"
                } else {
                    "Configure a Wi-Fi Input target IP in Settings or scan above to save it."
                }
                ConnectionMode.BLUETOOTH -> if (vm.btAddress.isNotBlank()) {
                    "Current: Bluetooth HID · ${vm.btAddress}"
                } else {
                    "Select a Bluetooth device in Settings to save it."
                }
                ConnectionMode.IR -> vm.selectedCustomIrRemote?.let {
                    "Current: Custom IR · ${it.name}"
                } ?: "Select or build a custom IR remote in Settings to save it as a device."
            }
            Text(currentSummary, color = TextDim, fontSize = 13.sp)
            OutlinedTextField(
                value = customName,
                onValueChange = { customName = it },
                label = { Text("Device name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Key3D("Save device", Modifier.fillMaxWidth(), base = Accent) {
                val saved = vm.saveCurrentDevice(customName)
                if (saved != null) {
                    customName = ""
                }
            }

            val unsavedCustomRemotes = vm.customIrRemotes.filter { remote ->
                val targetId = SavedDevice.irId(remote.id)
                vm.savedDevices.none { it.id == targetId }
            }
            if (unsavedCustomRemotes.isNotEmpty()) {
                Text("Quick-save custom IR remotes", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                unsavedCustomRemotes.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { remote ->
                            Key3D(
                                label = "+ ${remote.name}",
                                modifier = Modifier.weight(1f),
                                faceHeight = 40.dp,
                                fontSize = 12.sp
                            ) { vm.saveCustomIrAsDevice(remote) }
                        }
                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { myDevicesExpanded = !myDevicesExpanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "My devices (${vm.savedDevices.size})",
                        color = TextMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when {
                            vm.activeSavedDevice != null -> "Active: ${vm.activeSavedDevice?.name}"
                            vm.savedDevices.isEmpty() -> "No saved devices yet"
                            myDevicesExpanded -> "Tap Connect or Remove on any saved device"
                            else -> "Tap Show to view ${vm.savedDevices.size} saved device(s)"
                        },
                        color = if (vm.activeSavedDevice != null) Good else TextDim,
                        fontSize = 12.sp
                    )
                }
                Key3D(
                    label = if (myDevicesExpanded) "Hide ▲" else "Show ▼",
                    modifier = Modifier.width(88.dp),
                    base = if (myDevicesExpanded) Accent else KeyBase,
                    faceHeight = 36.dp,
                    fontSize = 12.sp
                ) { myDevicesExpanded = !myDevicesExpanded }
            }

            AnimatedVisibility(visible = myDevicesExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (vm.savedDevices.isEmpty()) {
                        Text(
                            "No saved devices yet. Pair a Wi-Fi TV, Wi-Fi Input target, Bluetooth device, or save a custom IR remote above.",
                            color = TextDim,
                            fontSize = 13.sp
                        )
                    } else {
                        vm.savedDevices.toList().forEach { device ->
                            val isActive = vm.activeSavedDeviceId == device.id
                            val subtitle = when (device.type) {
                                SavedDeviceType.WIFI_TV -> "${device.brand?.label ?: "Wi-Fi TV"} · ${device.host}"
                                SavedDeviceType.WIFI_INPUT -> if (device.id.startsWith("winput:p2p:")) {
                                    "Wi-Fi Direct · ${device.host}"
                                } else {
                                    "Wi-Fi Input · ${device.host}"
                                }
                                SavedDeviceType.BLUETOOTH_HID ->
                                    "Bluetooth · ${device.btAddress}" + if (device.btMouse) " · Mouse on" else ""
                                SavedDeviceType.CUSTOM_IR -> {
                                    val remote = vm.customIrRemotes.firstOrNull { it.id == device.irRemoteId }
                                    if (remote != null) {
                                        "${remote.applianceType} · ${remote.buttons.size} buttons"
                                    } else {
                                        "Custom IR · ${device.irRemoteId}"
                                    }
                                }
                            }
                            Card3D(
                                cornerRadius = 18.dp,
                                elevated = true,
                                accentBorder = if (isActive) DpadGlow else null,
                                contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(device.name, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        Text(subtitle, color = TextDim, fontSize = 12.sp)
                                    }
                                    Badge3D(
                                        text = device.type.label,
                                        tone = if (isActive) Accent else TextDim
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Key3D(
                                        label = if (isActive) "Active" else "Connect",
                                        modifier = Modifier.weight(1f),
                                        base = if (isActive) Accent else KeyBase,
                                        faceHeight = 40.dp,
                                        fontSize = 13.sp
                                    ) { vm.selectAndConnectSavedDevice(device) }
                                    Key3D(
                                        label = "Remove",
                                        modifier = Modifier.width(104.dp),
                                        base = Danger,
                                        faceHeight = 40.dp,
                                        fontSize = 13.sp
                                    ) { vm.removeSavedDevice(device.id) }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun QuickControlCard(vm: RemoteViewModel) {
    val context = LocalContext.current
    val style = vm.inAppCardStyle
    val device = vm.activeSavedDevice ?: vm.savedDevices.firstOrNull()
    val customRemote = device?.takeIf { it.type == SavedDeviceType.CUSTOM_IR }
        ?.let { d -> vm.customIrRemotes.firstOrNull { it.id == d.irRemoteId } }

    val cardShape = RoundedCornerShape(24.dp)
    val cardTitleColor = when (style) {
        WidgetStyle.LIGHT -> Color(0xFF141C2E)
        WidgetStyle.DARK -> Color(0xFFF5F7FA)
        WidgetStyle.GLASSMORPHISM -> Color.White
    }
    val cardSubColor = when (style) {
        WidgetStyle.LIGHT -> Color(0xFF535E76)
        WidgetStyle.DARK -> Color(0xFF9AA3B5)
        WidgetStyle.GLASSMORPHISM -> Color.White.copy(alpha = 0.85f)
    }
    val cardKeyBase = when (style) {
        WidgetStyle.LIGHT -> Color(0xE6EEF2F8)
        WidgetStyle.DARK -> Color(0xE6282C38)
        WidgetStyle.GLASSMORPHISM -> Color(0xFF2B3448)
    }
    val cardModifier = when (style) {
        WidgetStyle.LIGHT -> Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xF5FFFFFF), Color(0xFFE7ECF5))), cardShape)
            .border(1.dp, Color(0xF2FFFFFF), cardShape)
        WidgetStyle.DARK -> Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xFF1E222B), Color(0xFF141720))), cardShape)
            .border(1.dp, Color.White.copy(alpha = 0.16f), cardShape)
        WidgetStyle.GLASSMORPHISM -> Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xEB181B24),
                        Color(0xEB222634)
                    )
                ),
                cardShape
            )
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFFC93B10).copy(alpha = 0.24f),
                        Color.Transparent
                    )
                ),
                cardShape
            )
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.14f),
                        Color.White.copy(alpha = 0.03f)
                    )
                ),
                cardShape
            )
            .border(1.dp, Color.White.copy(alpha = 0.34f), cardShape)
    }

    Box(modifier = cardModifier.padding(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device?.name ?: "Quick-control card",
                        color = cardTitleColor,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = device?.let { "${it.type.label} · Quick controls" }
                            ?: "Save or select a device below to enable quick controls",
                        color = cardSubColor,
                        fontSize = 12.sp
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WidgetStyle.values().forEach { candidate ->
                    Key3D(
                        label = candidate.label,
                        modifier = Modifier.weight(1f),
                        base = if (style == candidate) Accent else cardKeyBase,
                        faceHeight = 36.dp,
                        fontSize = 11.sp
                    ) { vm.setInAppCardStyle(candidate) }
                }
            }

            if (device != null) {
                if (device.type == SavedDeviceType.CUSTOM_IR && customRemote != null && customRemote.buttons.isNotEmpty()) {
                    val buttons = customRemote.buttons.take(7)
                    val powerBtn = buttons.firstOrNull {
                        it.role == CustomIrButtonRole.POWER || it.label.contains("power", ignoreCase = true)
                    } ?: buttons.first()
                    val remaining = buttons.filter { it.id != powerBtn.id }

                    Key3D(
                        label = powerBtn.label,
                        modifier = Modifier.fillMaxWidth(),
                        base = Danger,
                        faceHeight = 44.dp,
                        fontSize = 14.sp
                    ) { vm.sendCustomIrButton(powerBtn) }

                    remaining.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { btn ->
                                Key3D(
                                    label = btn.label,
                                    modifier = Modifier.weight(1f),
                                    base = cardKeyBase,
                                    faceHeight = 42.dp,
                                    fontSize = 12.sp
                                ) { vm.sendCustomIrButton(btn) }
                            }
                            repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                } else {
                    Key3D(
                        label = WidgetAction.POWER.label,
                        modifier = Modifier.fillMaxWidth(),
                        base = Danger,
                        faceHeight = 44.dp,
                        fontSize = 14.sp
                    ) { vm.sendQuickCardAction(device, WidgetAction.POWER) }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(WidgetAction.VOL_DOWN, WidgetAction.MUTE, WidgetAction.VOL_UP).forEach { action ->
                            Key3D(
                                label = action.label,
                                modifier = Modifier.weight(1f),
                                base = cardKeyBase,
                                faceHeight = 42.dp,
                                fontSize = 12.sp
                            ) { vm.sendQuickCardAction(device, action) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(WidgetAction.BACK, WidgetAction.HOME, WidgetAction.OK).forEach { action ->
                            Key3D(
                                label = action.label,
                                modifier = Modifier.weight(1f),
                                base = cardKeyBase,
                                faceHeight = 42.dp,
                                fontSize = 12.sp
                            ) { vm.sendQuickCardAction(device, action) }
                        }
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                if (appWidgetManager.isRequestPinAppWidgetSupported) {
                    Key3D(
                        label = "Pin widget to home screen",
                        modifier = Modifier.fillMaxWidth(),
                        base = Accent,
                        faceHeight = 40.dp,
                        fontSize = 12.sp
                    ) {
                        appWidgetManager.requestPinAppWidget(
                            ComponentName(context, TvRemoteWidgetProvider::class.java),
                            null,
                            null
                        )
                    }
                }
            }
        }
    }
}
