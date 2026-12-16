package com.harold.tvremote

import android.annotation.SuppressLint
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

/** Pairing screen for Bluetooth keyboard mode: permission, discoverable, paired devices, connect. */
@SuppressLint("MissingPermission")
@Composable
fun BluetoothSection(vm: RemoteViewModel) {
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    val problem = remember(refresh) { BluetoothSupport.problem(ctx) }
    val devices = remember(refresh, problem) { BluetoothSupport.pairedDevices(ctx) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
    }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refresh++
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
            Key3D("Check again", Modifier.fillMaxWidth()) { refresh++ }
        }
        Text(vm.status, color = TextDim, fontSize = 13.sp)
    }

    SectionCardPublic("Pair with PC, laptop, or TV") {
        Text(
            "1. On Windows/Mac: Bluetooth settings -> Add device (or on TCL TV: Remotes & accessories -> Pair accessory).\n" +
                "2. Tap Make phone discoverable below.\n" +
                "3. Choose this phone on your PC or TV and accept the pairing.\n" +
                "4. Come back, tap Refresh, then Connect next to the device.",
            color = TextMain,
            fontSize = 14.sp
        )
        Key3D("Make phone discoverable", Modifier.fillMaxWidth(), base = Accent) {
            if (problem == null) {
                discoverable.launch(
                    Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                )
            } else refresh++
        }
        Key3D("Refresh paired devices", Modifier.fillMaxWidth()) { refresh++ }
    }

    var pairedExpanded by rememberSaveable { mutableStateOf(false) }
    val selectedDevice = devices.firstOrNull { it.address == vm.btAddress }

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
                        selectedDevice != null && vm.connected -> "Connected: ${selectedDevice.name ?: selectedDevice.address}"
                        selectedDevice != null -> "Selected: ${selectedDevice.name ?: selectedDevice.address}"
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
                    val selected = d.address == vm.btAddress
                    val rowShape = RoundedCornerShape(16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(GlassSurface, rowShape)
                            .border(1.dp, if (selected) DpadGlow else GlassBorder, rowShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.name ?: d.address, color = TextMain, fontWeight = FontWeight.SemiBold)
                            Text(d.address, color = TextDim, fontSize = 12.sp)
                        }
                        Key3D(
                            if (selected && vm.connected) "Connected" else "Connect",
                            Modifier.padding(start = 8.dp).width(104.dp),
                            base = if (selected) Accent else KeyBase,
                            faceHeight = 38.dp,
                            fontSize = 13.sp
                        ) {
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
