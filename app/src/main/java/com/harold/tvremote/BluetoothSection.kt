package com.harold.tvremote

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pairing screen for Bluetooth keyboard mode: permission, discoverable, automated scan, paired & available devices, connect. */
@SuppressLint("MissingPermission")
@Composable
fun BluetoothSection(vm: RemoteViewModel) {
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    var scanNotice by remember { mutableStateOf("") }

    val btDiscovery = remember(ctx) { BluetoothDiscoveryController(ctx) }
    val btScanState by btDiscovery.state.collectAsState()

    val problem = remember(refresh, btScanState.btEnabled) { BluetoothSupport.problem(ctx) }
    val devices = remember(refresh, problem, btScanState.pairedDevices) {
        if (btScanState.pairedDevices.isNotEmpty()) {
            btScanState.pairedDevices
        } else {
            BluetoothSupport.pairedDevices(ctx).map {
                BluetoothDiscoveredDevice(
                    name = it.name ?: it.address,
                    address = it.address,
                    bonded = true
                )
            }
        }
    }

    var pairedExpanded by rememberSaveable { mutableStateOf(false) }
    var availableExpanded by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(btDiscovery) {
        btDiscovery.onDeviceBonded = { bondedAddress ->
            refresh++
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

    LaunchedEffect(btScanState.scanning, btScanState.availableDevices.size) {
        if (btScanState.scanning || btScanState.availableDevices.isNotEmpty()) {
            availableExpanded = true
        }
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        btDiscovery.refresh()
    }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refresh++
        btDiscovery.refresh()
    }
    val btEnableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        refresh++
        if (result.resultCode == Activity.RESULT_OK) {
            scanNotice = ""
            btDiscovery.startDiscoveryAfterEnable()
        } else {
            scanNotice = "Bluetooth remained off — turn on Bluetooth to scan for nearby devices."
        }
    }
    val scanPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        when (btDiscovery.planScan()) {
            BtScanStep.READY_TO_SCAN -> {
                scanNotice = ""
                btDiscovery.startDiscoveryAfterEnable()
            }
            BtScanStep.REQUEST_ENABLE_BT -> {
                btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            BtScanStep.REQUEST_PERMISSIONS -> {
                scanNotice = "Bluetooth scan permission is required to discover nearby devices."
            }
            BtScanStep.UNSUPPORTED_NO_ADAPTER -> {
                scanNotice = "This phone has no Bluetooth adapter."
            }
        }
    }

    fun startBluetoothScanFlow() {
        availableExpanded = true
        btDiscovery.refresh()
        when (btDiscovery.planScan()) {
            BtScanStep.READY_TO_SCAN -> {
                scanNotice = ""
                btDiscovery.startDiscoveryAfterEnable()
            }
            BtScanStep.REQUEST_PERMISSIONS -> {
                val missing = BluetoothSupport.missingScanPermissions(ctx)
                if (missing.isNotEmpty()) {
                    scanPermLauncher.launch(missing.toTypedArray())
                }
            }
            BtScanStep.REQUEST_ENABLE_BT -> {
                btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            BtScanStep.UNSUPPORTED_NO_ADAPTER -> {
                scanNotice = "This phone has no Bluetooth adapter."
            }
        }
    }

    SectionCardPublic("Bluetooth keyboard & PC mouse") {
        Text(
            "Acts as a wireless Bluetooth keyboard and trackpad for Windows PCs, macOS, Linux, and TVs. " +
                "For TVs, Wi-Fi stays the main mode (Bluetooth cannot launch apps by ID).",
            color = TextDim,
            fontSize = 13.sp
        )
        if (!BluetoothSupport.hidAvailable) {
            Text("This needs Android 9 or newer.", color = DangerText, fontSize = 13.sp)
            return@SectionCardPublic
        }
        val missing = BluetoothSupport.missingPermissions(ctx)
        if (missing.isNotEmpty()) {
            Key3D("Allow Bluetooth permission", Modifier.fillMaxWidth(), base = Accent) {
                permissions.launch(missing.toTypedArray())
            }
        } else if (problem != null) {
            Text(problem, color = Warn, fontSize = 13.sp)
            Key3D("Check again", Modifier.fillMaxWidth()) {
                refresh++
                btDiscovery.refresh()
            }
        }
        DeckoraConnectingBadge(
            status = vm.status,
            connected = vm.connected
        )
    }

    SectionCardPublic("Pair with PC, laptop, or TV") {
        Text(
            "1. Tap Scan for Bluetooth devices below to find nearby PCs or TVs, or make this phone discoverable.\n" +
                "2. On Windows/Mac: Bluetooth settings -> Add device (or on TCL TV: Remotes & accessories -> Pair accessory).\n" +
                "3. Accept the pairing prompt on both devices.\n" +
                "4. Tap Connect next to your device in Paired devices.",
            color = TextMain,
            fontSize = 14.sp
        )
        DeckoraAnimatedProgressBanner(
            title = "Scanning for Bluetooth devices",
            detail = btScanState.statusMessage.ifBlank { "Discovering nearby Bluetooth HID & audio targets..." },
            active = btScanState.scanning
        )
        Key3D(
            label = if (btScanState.scanning) "Scanning for Bluetooth devices..." else "Scan for Bluetooth devices",
            modifier = Modifier.fillMaxWidth(),
            base = Accent,
            faceHeight = 48.dp
        ) {
            if (btScanState.scanning) {
                btDiscovery.stopDiscovery()
            } else {
                startBluetoothScanFlow()
            }
        }
        Key3D("Make phone discoverable", Modifier.fillMaxWidth(), faceHeight = 48.dp) {
            if (problem == null) {
                vm.prepareBluetoothHidForPairing()
                discoverable.launch(
                    Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                )
            } else {
                startBluetoothScanFlow()
            }
        }
        Key3D("Refresh paired devices", Modifier.fillMaxWidth(), faceHeight = 48.dp) {
            refresh++
            btDiscovery.refresh()
        }
    }

    val selectedDevice = devices.firstOrNull {
        BluetoothDiscoveryLogic.normalizeMac(it.address) == BluetoothDiscoveryLogic.normalizeMac(vm.btAddress)
    }

    Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { pairedExpanded = !pairedExpanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Paired devices (${devices.size})",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when {
                        selectedDevice != null && vm.connected -> "Connected: ${selectedDevice.name}"
                        selectedDevice != null -> "Selected: ${selectedDevice.name}"
                        devices.isEmpty() -> "No paired devices yet"
                        pairedExpanded -> "Tap a device to connect"
                        else -> "Tap Show to pick from ${devices.size} paired devices"
                    },
                    color = if (selectedDevice != null && vm.connected) Good else TextDim,
                    fontSize = 12.sp
                )
            }
            Key3D(
                label = if (pairedExpanded) "Hide ▲" else "Show ▼",
                modifier = Modifier.width(88.dp),
                base = if (pairedExpanded) Accent else KeyBase,
                faceHeight = 36.dp,
                fontSize = 12.sp
            ) { pairedExpanded = !pairedExpanded }
        }

        AnimatedVisibility(visible = pairedExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (devices.isEmpty()) {
                    Text("No paired devices to show yet.", color = TextDim, fontSize = 13.sp)
                }
                devices.forEach { d ->
                    val selected = BluetoothDiscoveryLogic.normalizeMac(d.address) ==
                        BluetoothDiscoveryLogic.normalizeMac(vm.btAddress)
                    val rowShape = RoundedCornerShape(16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(PanelElevated, rowShape)
                            .border(1.dp, if (selected) Accent else BorderSubtle, rowShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.name, color = TextMain, fontWeight = FontWeight.SemiBold)
                            Text(d.address, color = TextDim, fontSize = 12.sp)
                        }
                        Key3D(
                            if (selected && vm.connected) "Connected" else "Connect",
                            Modifier.padding(start = 8.dp).width(104.dp),
                            base = if (selected) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            btDiscovery.prepareForConnect()
                            vm.selectBluetoothDevice(d.address)
                            vm.connect()
                        }
                    }
                }
            }
        }
        if (vm.btAddress.isNotBlank()) {
            Key3D("Disconnect", Modifier.fillMaxWidth()) { vm.disconnect() }
        }
    }

    Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { availableExpanded = !availableExpanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Available devices (${btScanState.availableDevices.size})",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when {
                        btScanState.scanning -> "Scanning nearby Bluetooth devices..."
                        btScanState.availableDevices.isEmpty() -> "Tap Scan for Bluetooth devices above"
                        availableExpanded -> "Tap Pair to bond and connect"
                        else -> "Tap Show to view ${btScanState.availableDevices.size} available device(s)"
                    },
                    color = if (btScanState.scanning) AccentText else TextDim,
                    fontSize = 12.sp
                )
            }
            Key3D(
                label = if (availableExpanded) "Hide ▲" else "Show ▼",
                modifier = Modifier.width(88.dp),
                base = if (availableExpanded) Accent else KeyBase,
                faceHeight = 48.dp,
                fontSize = 12.sp
            ) { availableExpanded = !availableExpanded }
        }

        if (scanNotice.isNotBlank()) {
            Text(scanNotice, color = Warn, fontSize = 12.sp)
        } else if (btScanState.statusMessage.isNotBlank()) {
            Text(btScanState.statusMessage, color = TextDim, fontSize = 12.sp)
        }

        AnimatedVisibility(visible = availableExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (btScanState.availableDevices.isEmpty()) {
                    Text(
                        if (btScanState.scanning) {
                            "Searching for nearby discoverable Bluetooth devices..."
                        } else {
                            "No unpaired Bluetooth devices discovered yet."
                        },
                        color = TextDim,
                        fontSize = 13.sp
                    )
                }
                btScanState.availableDevices.forEach { d ->
                    val rowShape = RoundedCornerShape(16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(PanelElevated, rowShape)
                            .border(1.dp, BorderSubtle, rowShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.name, color = TextMain, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (d.rssi != null) "${d.address} · ${d.rssi} dBm" else d.address,
                                color = TextDim,
                                fontSize = 12.sp
                            )
                        }
                        Key3D(
                            label = "Pair",
                            modifier = Modifier.padding(start = 8.dp).width(96.dp),
                            base = Accent,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            btDiscovery.pairDevice(d.address)
                        }
                    }
                }
            }
        }
    }

    SectionCardPublic("PC / Laptop mouse & trackpad") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Enable cursor, Left/Right click, and two-finger scroll on the Touchpad tab. On by default. Reconnect after changing.",
                color = TextDim,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            Switch(checked = vm.btMouse, onCheckedChange = { vm.setBluetoothMouse(it) })
        }
    }
}

@Composable
fun SectionCardPublic(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card3D(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 24.dp
    ) {
        Text(title, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        content()
    }
}
