package com.harold.tvremote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Dedicated Apps tab (4-tab Deckora navigation):
 * - TV app shortcuts (YouTube, Netflix, custom app IDs / deep links, Find apps on Samsung)
 * - PC app launcher & custom shortcuts when controlling a PC via Wi-Fi Input
 */
@Composable
fun AppsTab(
    vm: RemoteViewModel,
    onOpenSettings: () -> Unit,
    onOpenDevices: () -> Unit
) {
    val isPcMode = vm.connectionMode == ConnectionMode.WIFI_INPUT
    var showPcSection by rememberSaveable(isPcMode) { mutableStateOf(isPcMode) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (isPcMode) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key3D(
                    label = "PC apps & power",
                    modifier = Modifier.weight(1f),
                    base = if (showPcSection) Accent else KeyBase,
                    faceHeight = 48.dp,
                    fontSize = 13.sp
                ) { showPcSection = true }
                Key3D(
                    label = "TV apps",
                    modifier = Modifier.weight(1f),
                    base = if (!showPcSection) Accent else KeyBase,
                    faceHeight = 48.dp,
                    fontSize = 13.sp
                ) { showPcSection = false }
            }
        }

        if (showPcSection && isPcMode) {
            AppsPowerShortcutsPanel(vm = vm)
        } else {
            Card3D(cornerRadius = 20.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${vm.brand.label} apps",
                            color = TextMain,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when (vm.connectionMode) {
                                ConnectionMode.WIFI -> "Tap any app to launch on your TV."
                                ConnectionMode.BLUETOOTH -> "App launch requires Wi-Fi mode (Bluetooth HID cannot launch apps by ID)."
                                ConnectionMode.IR -> "App launch requires Wi-Fi mode (IR mode uses TV menus)."
                                ConnectionMode.WIFI_INPUT -> "Switch to Wi-Fi TV mode to launch TV apps, or use PC apps above."
                            },
                            color = TextDim,
                            fontSize = 12.sp
                        )
                    }
                }

                if (vm.apps.isEmpty()) {
                    Text(
                        text = "No apps registered for ${vm.brand.label} yet.",
                        color = TextDim,
                        fontSize = 13.sp
                    )
                } else {
                    vm.apps.chunked(2).forEach { rowApps ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowApps.forEach { app ->
                                Key3D(
                                    label = app.name,
                                    modifier = Modifier.weight(1f),
                                    base = PanelElevated,
                                    faceHeight = 58.dp,
                                    fontSize = 14.sp
                                ) { vm.launch(app) }
                            }
                            if (rowApps.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (vm.connectionMode == ConnectionMode.WIFI && vm.brand == Brand.SAMSUNG) {
                        Key3D(
                            label = "Find apps on TV",
                            modifier = Modifier.weight(1f),
                            base = SecondaryAccent,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) { vm.listAppsOnTv() }
                    }
                    Key3D(
                        label = "Manage apps",
                        modifier = Modifier.weight(1f),
                        base = KeyBase,
                        faceHeight = 48.dp,
                        fontSize = 13.sp,
                        onClick = onOpenSettings
                    )
                }
            }

            Card3D(cornerRadius = 20.dp) {
                Text("Quick actions", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Key3D(
                        label = "Switch device",
                        modifier = Modifier.weight(1f),
                        base = KeyBase,
                        faceHeight = 48.dp,
                        fontSize = 13.sp,
                        onClick = onOpenDevices
                    )
                    Key3D(
                        label = "Settings",
                        modifier = Modifier.weight(1f),
                        base = KeyBase,
                        faceHeight = 48.dp,
                        fontSize = 13.sp,
                        onClick = onOpenSettings
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}
