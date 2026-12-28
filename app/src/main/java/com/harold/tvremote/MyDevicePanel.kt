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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
                faceHeight = 48.dp,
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
            Key3D("Save device", Modifier.fillMaxWidth(), base = Accent, faceHeight = 48.dp) {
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
                                faceHeight = 48.dp,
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
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { myDevicesExpanded = !myDevicesExpanded },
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
                            myDevicesExpanded -> "Tap any saved device card to connect"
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
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) { myDevicesExpanded = !myDevicesExpanded }
            }

            AnimatedVisibility(visible = myDevicesExpanded) {
                SavedDevicesListContent(
                    devices = vm.savedDevices.toList(),
                    activeDeviceId = vm.activeSavedDeviceId,
                    onSelectDevice = { vm.selectAndConnectSavedDevice(it) },
                    onDeleteDevice = { vm.removeSavedDevice(it.id) },
                    customRemotes = vm.customIrRemotes.toList()
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
fun SavedDevicesListContent(
    devices: List<SavedDevice>,
    activeDeviceId: String?,
    onSelectDevice: (SavedDevice) -> Unit,
    onDeleteDevice: (SavedDevice) -> Unit,
    modifier: Modifier = Modifier,
    customRemotes: List<CustomIrRemote> = emptyList()
) {
    val palette = LocalTvPalette.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (devices.isEmpty()) {
            Text(
                text = "No saved devices yet. Pair a Wi-Fi TV, Wi-Fi Input target, Bluetooth device, or save a custom IR remote above.",
                color = palette.textDim,
                fontSize = 13.sp
            )
        } else {
            devices.forEach { device ->
                val isActive = activeDeviceId == device.id
                val customRemote = if (device.type == SavedDeviceType.CUSTOM_IR) {
                    customRemotes.firstOrNull { it.id == device.irRemoteId }
                } else {
                    null
                }
                val iconKind = device.resolveIconKind(customRemote)
                val subtitle = when (device.type) {
                    SavedDeviceType.WIFI_TV -> "${device.brand?.label ?: "Wi-Fi TV"} · ${device.host}"
                    SavedDeviceType.WIFI_INPUT -> when {
                        device.id.startsWith("winput:p2p:") -> "Wi-Fi Direct · ${device.host}"
                        device.inputTarget == WifiInputTarget.ANDROID ->
                            "Android · ${device.host.ifBlank { device.remoteEndpoint }}"
                        else -> "PC / Input · ${device.host.ifBlank { device.remoteEndpoint }}"
                    }
                    SavedDeviceType.BLUETOOTH_HID ->
                        "Bluetooth · ${device.btAddress}" + if (device.btMouse) " · Mouse on" else ""
                    SavedDeviceType.CUSTOM_IR -> if (customRemote != null) {
                        "${customRemote.applianceType} · ${customRemote.buttons.size} buttons"
                    } else {
                        "${device.applianceCategory?.label ?: "Custom IR"} · ${device.irRemoteId}"
                    }
                }
                val cardShape = RoundedCornerShape(18.dp)
                val iconBadgeShape = RoundedCornerShape(12.dp)
                val cardBorder = if (isActive) palette.accent else palette.borderSubtle
                val iconBadgeBg = if (isActive) palette.primaryContainer else palette.panel
                val iconTint = if (isActive) palette.onPrimaryContainer else palette.accent

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("${DeckoraTestTags.SAVED_DEVICE_CARD_PREFIX}${device.id}")
                        .clip(cardShape)
                        .background(palette.panelElevated, cardShape)
                        .border(if (isActive) 1.5.dp else 1.dp, cardBorder, cardShape)
                        .clickable(role = Role.Button) { onSelectDevice(device) }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("${DeckoraTestTags.SAVED_DEVICE_ICON_PREFIX}${device.id}")
                                .clip(iconBadgeShape)
                                .background(iconBadgeBg, iconBadgeShape)
                                .border(1.dp, if (isActive) palette.accent else palette.borderSubtle, iconBadgeShape),
                            contentAlignment = Alignment.Center
                        ) {
                            DeviceTypeIcon(
                                kind = iconKind,
                                tint = iconTint,
                                modifier = Modifier.size(22.dp),
                                contentDescription = iconKind.contentDescription
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.name,
                                color = palette.textMain,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                color = palette.textDim,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Badge3D(
                            text = if (isActive) "Active" else device.type.label,
                            tone = if (isActive) palette.good else palette.accent
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D(
                            label = if (isActive) "Active" else "Connect",
                            modifier = Modifier.weight(1f),
                            base = if (isActive) palette.accent else palette.keyBase,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) { onSelectDevice(device) }
                        Key3D(
                            label = "Remove",
                            modifier = Modifier.width(104.dp),
                            base = palette.danger,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) { onDeleteDevice(device) }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickControlCard(vm: RemoteViewModel) {
    val context = LocalContext.current
    val outerPalette = LocalTvPalette.current
    val style = vm.inAppCardStyle
    val device = vm.activeSavedDevice ?: vm.savedDevices.firstOrNull()
    val customRemote = device?.takeIf { it.type == SavedDeviceType.CUSTOM_IR }
        ?.let { d -> vm.customIrRemotes.firstOrNull { it.id == d.irRemoteId } }

    // Ensure Light/Dark/Glassmorphism preview styles always render with >= 4.5:1 contrast.
    val previewPalette = when (style) {
        WidgetStyle.LIGHT -> LightTvPalette
        WidgetStyle.DARK -> DarkTvPalette
        WidgetStyle.GLASSMORPHISM -> outerPalette
    }

    CompositionLocalProvider(LocalTvPalette provides previewPalette) {
        val palette = LocalTvPalette.current
        val cardShape = RoundedCornerShape(24.dp)
        val surfaceColor = when (style) {
            WidgetStyle.LIGHT -> palette.panel
            WidgetStyle.DARK -> palette.panel
            WidgetStyle.GLASSMORPHISM -> palette.panelElevated
        }
        val borderColor = when (style) {
            WidgetStyle.LIGHT -> palette.accent
            WidgetStyle.DARK -> palette.borderSubtle
            WidgetStyle.GLASSMORPHISM -> palette.accent
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(surfaceColor, cardShape)
                .border(1.dp, borderColor, cardShape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (device != null) {
                    val iconKind = device.resolveIconKind(customRemote)
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.primaryContainer, RoundedCornerShape(10.dp))
                            .border(1.dp, palette.accent, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        DeviceTypeIcon(
                            kind = iconKind,
                            tint = palette.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                            contentDescription = iconKind.contentDescription
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device?.name ?: "Quick-control card",
                        color = palette.textMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = device?.let { "${it.type.label} · Quick controls (${style.label})" }
                            ?: "Save or select a device below to enable quick controls",
                        color = palette.textDim,
                        fontSize = 12.sp
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WidgetStyle.selectableStyles.forEach { candidate ->
                    Key3D(
                        label = candidate.label,
                        modifier = Modifier.weight(1f),
                        base = if (style == candidate) palette.accent else palette.keyBase,
                        faceHeight = 48.dp,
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
                        base = palette.danger,
                        faceHeight = 48.dp,
                        fontSize = 14.sp
                    ) { vm.sendCustomIrButton(powerBtn) }

                    remaining.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { btn ->
                                Key3D(
                                    label = btn.label,
                                    modifier = Modifier.weight(1f),
                                    base = palette.keyBase,
                                    faceHeight = 48.dp,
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
                        base = palette.danger,
                        faceHeight = 48.dp,
                        fontSize = 14.sp
                    ) { vm.sendQuickCardAction(device, WidgetAction.POWER) }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(WidgetAction.VOL_DOWN, WidgetAction.MUTE, WidgetAction.VOL_UP).forEach { action ->
                            Key3D(
                                label = action.label,
                                modifier = Modifier.weight(1f),
                                base = palette.keyBase,
                                faceHeight = 48.dp,
                                fontSize = 12.sp
                            ) { vm.sendQuickCardAction(device, action) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(WidgetAction.BACK, WidgetAction.HOME, WidgetAction.OK).forEach { action ->
                            Key3D(
                                label = action.label,
                                modifier = Modifier.weight(1f),
                                base = palette.keyBase,
                                faceHeight = 48.dp,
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
                        base = palette.accent,
                        faceHeight = 48.dp,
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
